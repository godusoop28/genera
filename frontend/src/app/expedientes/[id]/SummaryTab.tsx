"use client";

import { PropertyTypeSelect, propertyTypeError, usePropertyCatalog } from "@/components/property/PropertyTypeSelect";
import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { Input } from "@/components/ui/Input";
import { Modal } from "@/components/ui/Modal";
import { MoneyInput } from "@/components/ui/MoneyInput";
import { ReasonModal } from "@/components/ui/ReasonModal";
import { Select } from "@/components/ui/Select";
import { Toggle } from "@/components/ui/Toggle";
import { useToast } from "@/components/ui/Toast";
import { listDocuments } from "@/lib/api/documents";
import {
  acceptProperty,
  assignAdvisor,
  classifyExpedienteProperty,
  correctExpediente,
  getClientData,
  listAssignableAdvisors,
  rejectProperty,
  signReception,
  updateClientData,
  type ClientDataUpdate,
  type AdvisorOption,
  type ExpedienteConfiguration,
} from "@/lib/api/expedientes";
import { generatePublicLink, getPublicLinkStatus, revokePublicLink } from "@/lib/api/public-link";
import type { ManualClientDataResponse, PublicLinkStatusResponse } from "@/lib/api/types";
import { errorText } from "@/lib/errors";
import { formatMoneyWithCurrency, moneyToRaw } from "@/lib/money";
import { frontendLink, uploadLinkIdentifier, uploadLinkMessage, whatsappShareUrl } from "@/lib/share-links";
import {
  accreditationLabels,
  formatDate,
  formatDateTime,
  legalStatusLabels,
  operationLabels,
  personTypeLabels,
  propertyTypeLabels,
  roleLabels,
  signerCharacterLabels,
} from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { Copy, FileSignature, Home, Link2, MessageCircle, Pencil, ShieldOff, ThumbsDown, ThumbsUp, UserCog } from "lucide-react";
import { useCallback, useEffect, useState, type ComponentProps } from "react";
import { DocumentTimingCard } from "./DocumentTimingCard";
import { ListingLinkCard } from "./ListingLinkCard";
import { PrivacyCard } from "./PrivacyCard";
import type { ExpedienteContext } from "./page";

export function SummaryTab({ expediente, participants, reload, freshPublicLink: newLink, setFreshPublicLink: setNewLink }: ExpedienteContext) {
  const { showToast } = useToast();
  const can = useCan();
  const [linkStatus, setLinkStatus] = useState<PublicLinkStatusResponse | null>(null);
  const [editing, setEditing] = useState(false);
  const [classifying, setClassifying] = useState(false);
  const pendingClassification = !expediente.propertySubtypeId;
  const [changingAdvisor, setChangingAdvisor] = useState(false);
  const [rejecting, setRejecting] = useState(false);
  const [busy, setBusy] = useState(false);
  // Controles de cambios #14 y #22: cuántos documentos están pendientes de entrega y qué servicios tiene.
  const [pendingDocs, setPendingDocs] = useState<number | null>(null);
  // Servicios (CC#22), precio sugerido por el cliente (CC#34) y datos de contacto (CC#39).
  const [clientData, setClientData] = useState<ManualClientDataResponse | null>(null);
  const services = clientData?.availableServices ?? null;

  useEffect(() => {
    listDocuments(expediente.id)
      .then((docs) => setPendingDocs(docs.filter((d) => d.markedPending).length))
      .catch(() => setPendingDocs(null));
    getClientData(expediente.id)
      .then(setClientData)
      .catch(() => setClientData(null));
  }, [expediente.id, expediente.updatedAt]);

  const loadLink = useCallback(() => {
    getPublicLinkStatus(expediente.id)
      .then((s) => setLinkStatus(s ?? null))
      .catch(() => undefined);
  }, [expediente.id]);

  useEffect(() => {
    loadLink();
  }, [loadLink]);

  const run = async (action: () => Promise<unknown>, success: string) => {
    setBusy(true);
    try {
      await action();
      showToast(success);
      await reload();
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
    }
  };

  const handleGenerateLink = async () => {
    setBusy(true);
    try {
      const link = await generatePublicLink(expediente.id);
      setNewLink(frontendLink(link.url, "carga"));
      showToast("Liga generada. Cópiala y compártela con el cliente; cualquier liga anterior dejó de funcionar.");
      loadLink();
      await reload();
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
    }
  };

  const handleRevoke = async () => {
    await run(() => revokePublicLink(expediente.id), "Liga revocada: el cliente ya no puede entrar con ella.");
    setNewLink(null);
    loadLink();
  };

  const linkState = !linkStatus
    ? { label: "Sin liga", tone: "neutral" as const }
    : linkStatus.usable
      ? { label: "Activa", tone: "success" as const }
      : linkStatus.revokedAt
        ? { label: "Revocada", tone: "danger" as const }
        : { label: "Vencida", tone: "warning" as const };

  return (
    <div className="flex flex-col gap-6">
      <Card>
        <CardHeader
          title="Datos del expediente"
          description="Cualquier corrección queda en la bitácora con quién la hizo y por qué; si ya había un contrato sin firmar, se genera una versión nueva."
        />
        <dl className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <Field label="Asesor asignado" value={expediente.assignedAdvisorName ?? "Sin asesor asignado"} />
          <Field label="Operación" value={operationLabels[expediente.operationType]} />
          <Field label="Tipo de cliente" value={personTypeLabels[expediente.personType]} />
          <Field label="Quién firma" value={signerCharacterLabels[expediente.signerCharacter]} />
          <Field label="Acreditación de la propiedad" value={accreditationLabels[expediente.accreditationType]} />
          <Field label="Tipo de inmueble" value={expediente.propertyTypeLabel ?? propertyTypeLabels[expediente.propertyCaseType]} />
          <Field label="Régimen de condominio" value={expediente.condominiumRegime ? "Sí" : "No"} />
          <Field label="Situación jurídica" value={legalStatusLabels[expediente.declaredLegalStatus]} />
          <Field label="Domicilio del inmueble" value={expediente.propertyAddress || "Se tomará de la escritura o el predial"} />
          {/* CC#49: nombre y clave de la propiedad; si faltan se dice que están pendientes. */}
          <Field label="Nombre de la propiedad (lo ve el cliente)" value={expediente.propertyReference || "Pendiente"} />
          <Field label="Clave de la propiedad" value={expediente.propertyKey || "Pendiente de asignar"} />
          <Field label="Servicios con los que cuenta" value={services?.trim() ? services : "Sin capturar (pestaña Datos del contrato)"} />
          {expediente.operationType !== "RENT" ? (
            <Field
              label="Precio de venta sugerido por el cliente"
              value={
                clientData?.suggestedPrice != null && clientData.suggestedPrice !== ""
                  ? `${formatMoneyWithCurrency(clientData.suggestedPrice)} (informativo)`
                  : "El cliente no lo indicó"
              }
            />
          ) : null}
          <Field
            label="Documentos pendientes de entrega"
            value={pendingDocs === null ? "—" : pendingDocs === 0 ? "Ninguno" : `${pendingDocs} (no bloquean el avance)`}
          />
          <Field label="Creado" value={formatDateTime(expediente.createdAt)} />
          <Field label="Última actualización" value={formatDateTime(expediente.updatedAt)} />
          {expediente.decisionReason ? <Field label="Motivo de la decisión" value={expediente.decisionReason} /> : null}
        </dl>
        <div className="mt-4 flex flex-wrap gap-2">
          {can("EXPEDIENT_EDIT") && expediente.correctable ? (
            <Button variant="secondary" size="sm" onClick={() => setEditing(true)}>
              <Pencil className="h-4 w-4" aria-hidden /> Corregir datos
            </Button>
          ) : null}
          {/* CC#39: si ya no admite correcciones, se dice por qué y qué procede, en lugar de ocultar el menú. */}
          {can("EXPEDIENT_EDIT") && !expediente.correctable ? (
            <div className="flex w-full flex-col gap-1">
              <Button variant="secondary" size="sm" disabled className="w-fit">
                <Pencil className="h-4 w-4" aria-hidden /> Corregir datos
              </Button>
              <p className="text-xs text-muted">
                No disponible: el contrato ya se firmó o el inmueble ya fue decidido, y esos documentos no se modifican. Para corregir un dato, el administrador debe
                autorizarlo y, si afecta al contrato, generar una adenda o un contrato nuevo.
              </p>
            </div>
          ) : null}
          {/* Control de Cambios #26: un registro anterior al catálogo queda pendiente hasta que se clasifica. */}
          {can("EXPEDIENT_EDIT") ? (
            <Button variant={pendingClassification ? "primary" : "secondary"} size="sm" onClick={() => setClassifying(true)}>
              <Home className="h-4 w-4" aria-hidden /> {pendingClassification ? "Clasificar tipo de inmueble" : "Cambiar tipo de inmueble"}
            </Button>
          ) : null}
          {/* Control de Cambios #24: el administrador o directivo cambia el asesor en cualquier etapa. */}
          {can("EXPEDIENT_ADVISOR_ASSIGN") ? (
            <Button variant="secondary" size="sm" onClick={() => setChangingAdvisor(true)}>
              <UserCog className="h-4 w-4" aria-hidden /> Cambiar asesor
            </Button>
          ) : null}
        </div>
      </Card>

      {/* CC#54: vínculo con la propiedad del CRM y su publicación de Century 21. */}
      <ListingLinkCard expediente={expediente} />

      <PrivacyCard expediente={expediente} reload={reload} phone={clientData?.phone} />

      {can("PUBLIC_LINK_GENERATE") ? <DocumentTimingCard expediente={expediente} participants={participants} /> : null}

      <Card>
        <CardHeader
          title="Liga del cliente"
          description="El cliente no tiene cuenta: entra con esta liga. Cada liga vence y solo la más reciente funciona. Por seguridad solo se muestra al generarla."
        />
        <div className="mb-3 flex flex-wrap items-center gap-2 text-sm">
          <Badge tone={linkState.tone}>{linkState.label}</Badge>
          {linkStatus?.expiresAt && linkStatus.usable ? <span className="text-muted">Vence el {formatDate(linkStatus.expiresAt)}</span> : null}
          {linkStatus?.lastUsedAt ? <span className="text-muted">· Último acceso: {formatDateTime(linkStatus.lastUsedAt)}</span> : null}
        </div>
        {newLink ? (
          <>
            <div className="mb-3 flex items-center gap-2 rounded-lg border border-border bg-app-bg px-3 py-2 text-sm">
              <code className="min-w-0 flex-1 truncate">{newLink}</code>
              <button
                type="button"
                onClick={() => {
                  navigator.clipboard.writeText(newLink);
                  showToast("Liga copiada.");
                }}
                aria-label="Copiar liga"
                className="text-muted hover:text-obsessed"
              >
                <Copy className="h-4 w-4" aria-hidden />
              </button>
            </div>
            <ShareMessage message={uploadLinkMessage(uploadLinkIdentifier(expediente), newLink)} phone={clientData?.phone} />
          </>
        ) : null}
        {can("PUBLIC_LINK_GENERATE") ? (
          <div className="flex flex-wrap gap-2">
            <Button onClick={handleGenerateLink} disabled={busy} size="sm">
              <Link2 className="h-4 w-4" aria-hidden /> {linkStatus ? "Generar liga nueva" : "Generar liga"}
            </Button>
            {linkStatus?.usable ? (
              <Button variant="danger" size="sm" onClick={handleRevoke} disabled={busy}>
                <ShieldOff className="h-4 w-4" aria-hidden /> Revocar liga
              </Button>
            ) : null}
          </div>
        ) : null}
        <p className="mt-3 text-xs text-muted">
          Al abrirla, el cliente ve su nombre y el domicilio del inmueble parcialmente ocultos para confirmar que es su expediente.
        </p>
      </Card>

      {expediente.status === "DOCUMENTS_APPROVED" && can("RECEPTION_SIGN") ? (
        <Card>
          <CardHeader
            title="Recepción documental"
            description="Todos los documentos obligatorios están aceptados. Firmar la recepción es opcional: el contrato ya se puede generar sin este paso."
          />
          <Button onClick={() => run(() => signReception(expediente.id), "Recepción firmada.")} disabled={busy}>
            <FileSignature className="h-4 w-4" aria-hidden /> Firmar recepción
          </Button>
        </Card>
      ) : null}

      {can("PROPERTY_DECIDE") && (expediente.correctable || expediente.status === "CONTRACT_SIGNED") && expediente.status !== "DRAFT" ? (
        <Card>
          <CardHeader
            title="Decisión sobre el inmueble"
            description={
              expediente.status === "CONTRACT_SIGNED"
                ? "El contrato está firmado por todas las partes: ya se puede aceptar el inmueble."
                : "Para aceptar el inmueble primero debe estar firmado el contrato de intermediación. Rechazarlo es posible en cualquier momento."
            }
          />
          <div className="flex flex-wrap gap-2">
            {expediente.status === "CONTRACT_SIGNED" ? (
              <Button onClick={() => run(() => acceptProperty(expediente.id), "Inmueble aceptado.")} disabled={busy}>
                <ThumbsUp className="h-4 w-4" aria-hidden /> Aceptar inmueble
              </Button>
            ) : null}
            <Button variant="danger" onClick={() => setRejecting(true)} disabled={busy}>
              <ThumbsDown className="h-4 w-4" aria-hidden /> Rechazar inmueble
            </Button>
          </div>
        </Card>
      ) : null}

      <ReasonModal
        open={rejecting}
        title="Rechazar inmueble"
        label="Motivo del rechazo"
        minLength={5}
        danger
        confirmLabel="Rechazar"
        onCancel={() => setRejecting(false)}
        onConfirm={async (reason) => {
          await run(() => rejectProperty(expediente.id, reason), "Inmueble rechazado.");
          setRejecting(false);
        }}
      />

      {editing ? (
        <CorrectionModal
          initial={{
            personType: expediente.personType,
            signedByAttorney: expediente.signedByAttorney,
            accreditationType: expediente.accreditationType,
            condominiumRegime: expediente.condominiumRegime,
            propertySubtypeId: expediente.propertySubtypeId,
            propertyTypeDetail: expediente.propertyTypeDetail ?? "",
            operationType: expediente.operationType,
            declaredLegalStatus: expediente.declaredLegalStatus,
            propertyAddress: expediente.propertyAddress ?? "",
            propertyReference: expediente.propertyReference ?? "",
          }}
          initialContact={contactCorrectionOf(clientData)}
          currentSubtype={expediente.propertySubtypeId ? { id: expediente.propertySubtypeId, label: expediente.propertyTypeLabel ?? "" } : null}
          onClose={() => setEditing(false)}
          onSave={async (config, contact, reason) => {
            await run(async () => {
              await correctExpediente(expediente.id, config, reason);
              // Solo los datos de contacto que cambiaron; el correo del cliente no toca ninguna cuenta del personal.
              if (contact) await updateClientData(expediente.id, { ...contact, reason });
              setClientData(await getClientData(expediente.id));
            }, "Datos corregidos y registrados en la bitácora.");
            setEditing(false);
          }}
        />
      ) : null}

      {classifying ? (
        <ClassifyPropertyModal
          initialSubtypeId={expediente.propertySubtypeId}
          initialDetail={expediente.propertyTypeDetail ?? ""}
          currentLabel={expediente.propertyTypeLabel}
          onClose={() => setClassifying(false)}
          onSave={async (subtypeId, detail, reason) => {
            await run(() => classifyExpedienteProperty(expediente.id, subtypeId, detail, reason), "Tipo de inmueble actualizado; quedó en el historial.");
            setClassifying(false);
          }}
        />
      ) : null}

      {changingAdvisor ? (
        <AdvisorModal
          currentId={expediente.assignedAdvisorId}
          onClose={() => setChangingAdvisor(false)}
          onSave={async (advisorId, reason) => {
            await run(() => assignAdvisor(expediente.id, advisorId, reason), "Asesor cambiado; quedó registrado en el historial.");
            setChangingAdvisor(false);
          }}
        />
      ) : null}
    </div>
  );
}

/** Control de Cambios #24: cambio de asesor asignado (queda en el historial: anterior, nuevo, quién y cuándo). */
function AdvisorModal({
  currentId,
  onClose,
  onSave,
}: {
  currentId: string | null;
  onClose: () => void;
  onSave: (advisorId: string, reason: string) => Promise<void>;
}) {
  const [advisors, setAdvisors] = useState<AdvisorOption[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [advisorId, setAdvisorId] = useState(currentId ?? "");
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    listAssignableAdvisors()
      .then(setAdvisors)
      .catch(() => setFailed(true));
  }, []);

  return (
    <Modal
      open
      onClose={onClose}
      title="Cambiar asesor asignado"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            disabled={busy || !advisorId || advisorId === currentId}
            onClick={async () => {
              setBusy(true);
              try {
                await onSave(advisorId, reason.trim());
              } finally {
                setBusy(false);
              }
            }}
          >
            Guardar
          </Button>
        </>
      }
    >
      {failed ? (
        <p className="text-sm text-danger-text">No se pudo cargar la lista de asesores. Cierra y vuelve a intentarlo.</p>
      ) : (
        <Select
          label="Asesor asignado"
          value={advisorId}
          disabled={advisors === null}
          onChange={(e) => setAdvisorId(e.target.value)}
          options={[
            { value: "", label: advisors === null ? "Cargando asesores…" : "Selecciona un asesor" },
            ...(advisors ?? []).map((a) => ({ value: a.id, label: a.roleCode === "ADVISOR" ? a.name : `${a.name} (${roleLabels[a.roleCode] ?? a.roleCode})` })),
          ]}
        />
      )}
      <label className="mb-1 mt-4 block text-sm font-medium text-obsessed">Motivo (opcional)</label>
      <textarea
        value={reason}
        onChange={(e) => setReason(e.target.value)}
        rows={2}
        maxLength={500}
        placeholder="Ej. El asesor anterior dejó la zona."
        className="w-full rounded-xl border border-border bg-card px-3.5 py-2.5 text-sm outline-none focus:border-gold"
      />
      <p className="mt-2 text-xs text-muted">El cambio queda en el historial del expediente con el asesor anterior, el nuevo, quién lo hizo y la fecha.</p>
    </Modal>
  );
}

/**
 * Control de Cambios #26: clasificar (o cambiar) el tipo de inmueble sin la corrección completa. El
 * servidor lo rechaza si cambia los documentos que se piden o el modelo de contrato.
 */
function ClassifyPropertyModal({
  initialSubtypeId,
  initialDetail,
  currentLabel,
  onClose,
  onSave,
}: {
  initialSubtypeId: string | null;
  initialDetail: string;
  currentLabel: string | null;
  onClose: () => void;
  onSave: (subtypeId: string, detail: string | undefined, reason: string) => Promise<void>;
}) {
  const { catalog } = usePropertyCatalog();
  const [subtypeId, setSubtypeId] = useState<string | null>(initialSubtypeId);
  const [detail, setDetail] = useState(initialDetail);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const problem = propertyTypeError(catalog, subtypeId, detail, initialSubtypeId);

  return (
    <Modal
      open
      onClose={onClose}
      title="Tipo de inmueble"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            disabled={busy || Boolean(problem) || (subtypeId === initialSubtypeId && detail === initialDetail)}
            onClick={async () => {
              if (!subtypeId) return;
              setBusy(true);
              try {
                await onSave(subtypeId, detail.trim() || undefined, reason.trim());
              } finally {
                setBusy(false);
              }
            }}
          >
            Guardar
          </Button>
        </>
      }
    >
      {currentLabel ? <p className="mb-4 text-sm text-muted">Actual: {currentLabel}</p> : null}
      <PropertyTypeSelect
        subtypeId={subtypeId}
        detail={detail}
        current={initialSubtypeId && currentLabel ? { id: initialSubtypeId, label: currentLabel } : null}
        onChange={(v) => {
          setSubtypeId(v.subtypeId);
          setDetail(v.detail);
        }}
      />
      <label className="mb-1 mt-4 block text-sm font-medium text-obsessed">Motivo (opcional)</label>
      <textarea
        value={reason}
        onChange={(e) => setReason(e.target.value)}
        rows={2}
        placeholder="Ej. La escritura indica uso habitacional."
        className="w-full rounded-xl border border-border bg-card px-3.5 py-2.5 text-sm outline-none focus:border-gold"
      />
      <p className="mt-2 text-xs text-muted">
        Queda en el historial. Si el nuevo tipo cambia los documentos que se piden o el modelo de contrato, hazlo desde &quot;Corregir datos&quot;.
      </p>
    </Modal>
  );
}

/**
 * CC#39: datos del cliente y del inmueble que también se corrigen desde este menú (todos los de
 * "Datos del cliente e inmueble", incluidos los opcionales vacíos). Valores como texto del campo.
 */
interface ContactCorrection {
  email: string;
  phone: string;
  notificationAddress: string;
  visitInstructions: string;
  authorizedPrice: string;
  landAreaM2: string;
  builtAreaM2: string;
  bedrooms: string;
  bathrooms: string;
  parkingSpots: string;
  conservationStatus: string;
  availableServices: string;
  relevantFeatures: string;
}

const NUMERIC_CORRECTIONS: (keyof ContactCorrection)[] = ["authorizedPrice", "landAreaM2", "builtAreaM2", "bedrooms", "bathrooms", "parkingSpots"];
const INTEGER_CORRECTIONS: (keyof ContactCorrection)[] = ["bedrooms", "parkingSpots"];

const correctionLabels: Record<keyof ContactCorrection, string> = {
  email: "Correo electrónico",
  phone: "Teléfono",
  notificationAddress: "Domicilio para notificaciones",
  visitInstructions: "Indicaciones para visitas",
  authorizedPrice: "Precio autorizado",
  landAreaM2: "Superficie de terreno",
  builtAreaM2: "Superficie de construcción",
  bedrooms: "Recámaras",
  bathrooms: "Baños",
  parkingSpots: "Estacionamientos",
  conservationStatus: "Estado de conservación",
  availableServices: "Servicios disponibles",
  relevantFeatures: "Características relevantes",
};

const asText = (v: string | number | null | undefined) => (v === null || v === undefined ? "" : String(v));

function contactCorrectionOf(d: ManualClientDataResponse | null): ContactCorrection {
  return {
    email: asText(d?.email),
    phone: asText(d?.phone),
    notificationAddress: asText(d?.notificationAddress),
    visitInstructions: asText(d?.visitInstructions),
    authorizedPrice: moneyToRaw(d?.authorizedPrice),
    landAreaM2: asText(d?.landAreaM2),
    builtAreaM2: asText(d?.builtAreaM2),
    bedrooms: asText(d?.bedrooms),
    bathrooms: asText(d?.bathrooms),
    parkingSpots: asText(d?.parkingSpots),
    conservationStatus: asText(d?.conservationStatus),
    availableServices: asText(d?.availableServices),
    relevantFeatures: asText(d?.relevantFeatures),
  };
}

/** Errores por campo: no se vacía un dato ya capturado (se corrige) y los números se validan. */
function correctionErrors(contact: ContactCorrection, initial: ContactCorrection): Partial<Record<keyof ContactCorrection, string>> {
  const errors: Partial<Record<keyof ContactCorrection, string>> = {};
  for (const key of Object.keys(contact) as (keyof ContactCorrection)[]) {
    const value = contact[key].trim();
    if (!value && initial[key].trim()) {
      errors[key] = "No se puede dejar vacío; escribe el valor correcto.";
      continue;
    }
    if (value && NUMERIC_CORRECTIONS.includes(key)) {
      const n = Number(value.replace(/,/g, ""));
      if (!Number.isFinite(n) || n < 0) errors[key] = "Escribe un número válido.";
      else if (INTEGER_CORRECTIONS.includes(key) && !Number.isInteger(n)) errors[key] = "Escribe un número entero.";
      else if (key === "authorizedPrice" && n === 0) errors[key] = "El precio debe ser mayor a cero.";
    }
  }
  const email = contact.email.trim();
  if (email && !EMAIL_PATTERN.test(email)) errors.email = "Escribe un correo válido, por ejemplo nombre@correo.com.";
  return errors;
}

/** Solo lo que cambió, ya convertido al tipo que guarda el backend. */
function correctionPatch(contact: ContactCorrection, initial: ContactCorrection): ClientDataUpdate | null {
  const changed = (Object.keys(contact) as (keyof ContactCorrection)[]).filter((k) => contact[k].trim() !== initial[k].trim());
  if (!changed.length) return null;
  return Object.fromEntries(changed.map((k) => [k, NUMERIC_CORRECTIONS.includes(k) ? Number(contact[k].trim().replace(/,/g, "")) : contact[k].trim()])) as ClientDataUpdate;
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

function CorrectionModal({
  initial,
  initialContact,
  currentSubtype,
  onClose,
  onSave,
}: {
  initial: ExpedienteConfiguration;
  initialContact: ContactCorrection;
  currentSubtype: { id: string; label: string } | null;
  onClose: () => void;
  /** contact: solo los campos que cambiaron (null = ninguno). */
  onSave: (config: ExpedienteConfiguration, contact: ClientDataUpdate | null, reason: string) => Promise<void>;
}) {
  const { catalog } = usePropertyCatalog();
  const [config, setConfig] = useState(initial);
  const [contact, setContact] = useState(initialContact);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const set = <K extends keyof ExpedienteConfiguration>(k: K, v: ExpedienteConfiguration[K]) => setConfig((c) => ({ ...c, [k]: v }));
  const setContactField = (k: keyof ContactCorrection, v: string) => setContact((c) => ({ ...c, [k]: v }));
  const errors = correctionErrors(contact, initialContact);
  const emailError = errors.email;
  const hasErrors = Object.keys(errors).length > 0;
  const field = (key: keyof ContactCorrection, extra?: Partial<ComponentProps<typeof Input>>) => (
    <Input label={correctionLabels[key]} value={contact[key]} error={errors[key]} onChange={(e) => setContactField(key, e.target.value)} {...extra} />
  );

  return (
    <Modal
      open
      onClose={onClose}
      title="Corregir datos del expediente"
      size="lg"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            disabled={
              busy ||
              reason.trim().length < 5 ||
              hasErrors ||
              Boolean(config.propertySubtypeId && propertyTypeError(catalog, config.propertySubtypeId, config.propertyTypeDetail ?? "", currentSubtype?.id))
            }
            onClick={async () => {
              setBusy(true);
              try {
                const contactPatch = correctionPatch(contact, initialContact);
                await onSave({ ...config, propertyReference: config.propertyReference?.trim() ?? "" }, contactPatch, reason.trim());
              } finally {
                setBusy(false);
              }
            }}
          >
            Guardar corrección
          </Button>
        </>
      }
    >
      <p className="mb-4 rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">
        Si cambias el tipo de persona o la acreditación, la lista de documentos se recalcula. Si ya había un contrato sin firmar, queda sin
        efecto y hay que generar una versión nueva. Para cambiar el tipo de persona, primero ajusta los participantes.
      </p>
      <div className="grid gap-4 sm:grid-cols-2">
        <Select
          label="Tipo de cliente"
          value={config.personType}
          onChange={(e) => set("personType", e.target.value as ExpedienteConfiguration["personType"])}
          options={Object.entries(personTypeLabels).map(([value, label]) => ({ value, label }))}
        />
        <Select
          label="Acreditación de la propiedad"
          value={config.accreditationType}
          onChange={(e) => set("accreditationType", e.target.value as ExpedienteConfiguration["accreditationType"])}
          options={Object.entries(accreditationLabels).map(([value, label]) => ({ value, label }))}
        />
        <PropertyTypeSelect
          subtypeId={config.propertySubtypeId}
          detail={config.propertyTypeDetail ?? ""}
          current={currentSubtype}
          onChange={(v) => setConfig((c) => ({ ...c, propertySubtypeId: v.subtypeId, propertyTypeDetail: v.detail }))}
        />
        <Select
          label="Operación"
          value={config.operationType}
          onChange={(e) => set("operationType", e.target.value as ExpedienteConfiguration["operationType"])}
          options={Object.entries(operationLabels).map(([value, label]) => ({ value, label }))}
        />
        <Select
          label="Situación jurídica declarada"
          value={config.declaredLegalStatus}
          onChange={(e) => set("declaredLegalStatus", e.target.value as ExpedienteConfiguration["declaredLegalStatus"])}
          options={Object.entries(legalStatusLabels).map(([value, label]) => ({ value, label }))}
        />
        <Input
          label="Domicilio del inmueble"
          value={config.propertyAddress}
          onChange={(e) => set("propertyAddress", e.target.value)}
          containerClassName="sm:col-span-2"
        />
        <Input
          label="Nombre o referencia del inmueble (lo ve el cliente)"
          value={config.propertyReference ?? ""}
          maxLength={120}
          placeholder="Ej. Casa Las Flores"
          hint="Ayuda al cliente a reconocer su liga y la identifica al compartirla por WhatsApp. No cambia el contrato."
          onChange={(e) => set("propertyReference", e.target.value)}
          containerClassName="sm:col-span-2"
        />
        <Toggle id="corr-condo" checked={config.condominiumRegime} onChange={(v) => set("condominiumRegime", v)} label="Régimen de condominio" />
        {config.personType === "FISICA" ? (
          <Toggle id="corr-att" checked={config.signedByAttorney} onChange={(v) => set("signedByAttorney", v)} label="Firma un apoderado" />
        ) : null}
      </div>
      <p className="mb-3 mt-5 border-t border-border pt-4 text-sm font-medium text-obsessed">Datos de contacto del cliente</p>
      <div className="grid gap-4 sm:grid-cols-2">
        <Input
          label="Correo electrónico"
          type="email"
          value={contact.email}
          error={emailError}
          hint="Es el correo de contacto del cliente; no cambia el acceso de ningún usuario del sistema."
          onChange={(e) => setContactField("email", e.target.value)}
        />
        {field("phone", { type: "tel", inputMode: "tel", placeholder: "777 123 4567" })}
        {field("notificationAddress", { containerClassName: "sm:col-span-2" })}
        {field("visitInstructions", { containerClassName: "sm:col-span-2" })}
      </div>
      <p className="mb-3 mt-5 border-t border-border pt-4 text-sm font-medium text-obsessed">Datos del inmueble y precio</p>
      <div className="grid gap-4 sm:grid-cols-2">
        <MoneyInput
          label={correctionLabels.authorizedPrice}
          value={contact.authorizedPrice}
          error={errors.authorizedPrice}
          onChange={(v) => setContactField("authorizedPrice", v)}
          hint="Es el precio del contrato; corregirlo deja sin efecto un contrato aún sin firmar."
        />
        {field("landAreaM2", { inputMode: "decimal", suffix: "m²" })}
        {field("builtAreaM2", { inputMode: "decimal", suffix: "m²" })}
        {field("bedrooms", { inputMode: "numeric" })}
        {field("bathrooms", { inputMode: "decimal" })}
        {field("parkingSpots", { inputMode: "numeric" })}
        {field("conservationStatus")}
        {field("availableServices", { containerClassName: "sm:col-span-2" })}
        {field("relevantFeatures", { containerClassName: "sm:col-span-2" })}
      </div>
      {/* CC#39: lo que no se corrige aquí se explica, en lugar de no aparecer. */}
      <div className="mt-5 border-t border-border pt-4">
        <p className="mb-2 text-sm font-medium text-obsessed">Datos que se corrigen con otro procedimiento</p>
        <ul className="flex flex-col gap-1.5 text-xs text-muted">
          <li>
            <strong className="text-obsessed">Titulares, apoderados y sus datos de identificación</strong> (nombre, RFC, CURP, identificación, domicilio, estado civil): pestaña
            Participantes; los leídos de documentos se confirman ahí.
          </li>
          <li>
            <strong className="text-obsessed">Datos legales del inmueble</strong> (escritura, registro, medidas): pestaña Datos del contrato.
          </li>
          <li>
            <strong className="text-obsessed">Asesor asignado</strong>: botón &quot;Cambiar asesor&quot; (solo administrador o directivo).
          </li>
          <li>
            <strong className="text-obsessed">Clave del inmueble</strong>: es un identificador; solo la asigna el administrador desde &quot;Claves de inmuebles&quot;.
          </li>
          <li>
            <strong className="text-obsessed">Folio del expediente</strong>: identificador inmutable; no se corrige.
          </li>
          <li>
            <strong className="text-obsessed">Contratos firmados, acuses emitidos y evidencias</strong>: no se modifican; la corrección queda en la bitácora.
          </li>
        </ul>
      </div>
      <label className="mb-1 mt-4 block text-sm font-medium text-obsessed">Motivo de la corrección</label>
      <textarea
        value={reason}
        onChange={(e) => setReason(e.target.value)}
        rows={2}
        placeholder="Ej. El cliente aclaró que la propiedad se acredita con contrato privado."
        className="w-full rounded-xl border border-border bg-card px-3.5 py-2.5 text-sm outline-none focus:border-gold"
      />
    </Modal>
  );
}

/** CC#35: vista previa del mensaje con el que se comparte la liga (identificador + texto + liga). */
function ShareMessage({ message, phone }: { message: string; phone?: string | null }) {
  const { showToast } = useToast();
  return (
    <div className="mb-3 rounded-lg border border-border p-3">
      <p className="mb-2 text-xs font-medium tracking-wide text-muted uppercase">Mensaje para WhatsApp (vista previa)</p>
      <p className="whitespace-pre-wrap break-words rounded-md bg-app-bg px-3 py-2 text-sm text-obsessed">{message}</p>
      <div className="mt-3 flex flex-wrap gap-2">
        <Button
          size="sm"
          variant="secondary"
          onClick={() => {
            navigator.clipboard.writeText(message);
            showToast("Mensaje copiado con la liga.");
          }}
        >
          <Copy className="h-4 w-4" aria-hidden /> Copiar mensaje
        </Button>
        <a
          href={whatsappShareUrl(message, phone)}
          target="_blank"
          rel="noopener noreferrer"
          className="inline-flex min-h-9 items-center gap-2 rounded-xl border border-border bg-card px-3 text-sm font-medium text-obsessed hover:border-gold/60"
        >
          <MessageCircle className="h-4 w-4" aria-hidden /> Abrir en WhatsApp
        </a>
      </div>
    </div>
  );
}

function Field({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt className="text-xs font-medium tracking-wide text-muted uppercase">{label}</dt>
      <dd className="mt-0.5 text-sm text-obsessed">{value}</dd>
    </div>
  );
}
