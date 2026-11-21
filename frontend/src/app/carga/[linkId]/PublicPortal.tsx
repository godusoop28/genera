"use client";

import { BrandFooter } from "@/components/brand/BrandFooter";
import { BrandLogo } from "@/components/brand/BrandLogo";
import { Stepper } from "@/components/documents/Stepper";
import { PrivacyNoticeCard } from "@/components/privacy/PrivacyNoticeCard";
import { SignatureMock } from "@/components/privacy/SignatureMock";
import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { MoneyInput } from "@/components/ui/MoneyInput";
import { SaveStatus } from "@/components/ui/SaveStatus";
import { ORG_OFFICE_ADDRESS, ORG_OFFICE_MAPS_URL } from "@/data/organization";
import {
  PRIVACY_CONSENT_TEXT,
  PRIVACY_SECONDARY_CONSENT_TEXT,
} from "@/data/privacy-reference";
import { ApiError } from "@/lib/api/client";
import { PortalSurveys } from "@/components/surveys/PortalSurveys";
import { markDocumentPrepDone } from "@/lib/api/surveys";
import {
  addPublicCoOwner,
  declareCivilStatus,
  declareParticipantContact,
  getClientData,
  getPublicExpediente,
  getPublicPrivacyStatus,
  listPublicDocuments,
  listPublicPhotos,
  reportNotRecognized,
  listPublicParticipants,
  recordPrivacyConsent,
  deferPublicPrivacy,
  removePublicCoOwner,
  renamePublicOwner,
  submitDocuments,
  updateClientData,
  uploadPublicDocumentVersion,
  uploadPublicPhotos,
  type PhotosResponse,
} from "@/lib/api/public";
import type {
  BackendCivilStatus,
  BackendMaritalRegime,
  PublicDocumentResponse,
  PublicExpedienteResponse,
  PublicParticipantResponse,
} from "@/lib/api/types";
import { PhotoPicker } from "@/components/photos/PhotoPicker";
import { documentTypeLabel } from "@/lib/document-type-labels";
import { moneyToRaw } from "@/lib/money";
import { readDraft, writeDraft } from "@/lib/drafts";
import { DraftSync, type DraftSaveState } from "@/lib/draft-sync";
import {
  ACCEPTED_FILE_TYPES,
  UploadValidationError,
} from "@/lib/upload-limits";
import {
  publicDraftTransport,
  sessionDraftStore,
} from "@/lib/use-server-draft";
import {
  civilStatusLabels,
  label,
  maritalRegimeLabels,
  participantRoleLabels,
  returnReasonLabels,
  ADDRESS_PROOF_KIND_LABELS,
  ADDRESS_PROOF_KINDS,
} from "@/lib/labels";
import {
  AlertTriangle,
  Bot,
  CheckCircle2,
  FileText,
  HelpCircle,
  Home,
  Loader2,
  MapPin,
  Pencil,
  Plus,
  ScanLine,
  ShieldCheck,
  Trash2,
  Upload,
  UserRound,
} from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

const steps = [
  "Confirmar",
  "Aviso de privacidad",
  "Tus datos",
  "Documentos",
  "Listo",
];

function initialStepFor(status: PublicExpedienteResponse["status"]): number {
  if (status === "DRAFT" || status === "WAITING_PRIVACY") return 2;
  if (status === "WAITING_DOCUMENTS" || status === "CORRECTIONS_REQUESTED")
    return 4;
  return 5;
}

/** Mientras se reciben o revisan sus documentos el cliente puede corregir a los propietarios (igual que el backend). */
function canEditOwners(expediente: PublicExpedienteResponse): boolean {
  return (
    expediente.personType === "FISICA" &&
    [
      "WAITING_DOCUMENTS",
      "DOCUMENTS_RECEIVED",
      "UNDER_REVIEW",
      "CORRECTIONS_REQUESTED",
    ].includes(expediente.status)
  );
}

/** Qué ve el cliente sobre el avance de su trámite, en lenguaje sencillo. */
const clientStatusText: Record<PublicExpedienteResponse["status"], string> = {
  DRAFT: "Tu expediente está listo para que empieces.",
  WAITING_PRIVACY: "Falta que aceptes el aviso de privacidad.",
  WAITING_DOCUMENTS: "Falta que cargues tus documentos.",
  DOCUMENTS_RECEIVED:
    "Recibimos tus documentos; nuestro equipo los está revisando.",
  UNDER_REVIEW: "Nuestro equipo está revisando tus documentos.",
  CORRECTIONS_REQUESTED:
    "Hay documentos que necesitamos que corrijas. Revisa el motivo en cada uno.",
  DOCUMENTS_APPROVED:
    "Tus documentos fueron aceptados. Sigue la preparación del contrato.",
  RECEPTION_SIGNED:
    "Tus documentos fueron aceptados. Estamos preparando tu contrato.",
  CONTRACT_PREPARATION: "Estamos preparando tu contrato.",
  READY_FOR_SIGNATURE:
    "Tu contrato está listo para firmarse; cada firmante recibirá su liga personal de firma.",
  CONTRACT_SIGNED:
    "Tu contrato quedó firmado. Tu asesor te entregará tu tanto firmado.",
  PROPERTY_ACCEPTED: "Tu inmueble fue aceptado. ¡Gracias!",
  PROPERTY_REJECTED: "Tu asesor se pondrá en contacto contigo.",
  CLOSED: "Este expediente está cerrado.",
};

export function PublicPortal({ token }: { token: string }) {
  const [expediente, setExpediente] = useState<PublicExpedienteResponse | null>(
    null,
  );
  // Al recargar la página el cliente vuelve al paso en el que iba. (Seguro de
  // leer en el estado inicial: nada depende del paso hasta cargar el expediente.)
  const stepKey = `portal:${token}:step`;
  const [savedStep] = useState(() => {
    const saved = readDraft<{ step: number; maxReached: number }>(stepKey);
    return saved && saved.step >= 1 && saved.step <= steps.length
      ? saved
      : null;
  });
  const [step, setStep] = useState(savedStep?.step ?? 1);
  const [maxReached, setMaxReached] = useState(
    savedStep ? Math.max(savedStep.step, savedStep.maxReached) : 1,
  );
  const [invalid, setInvalid] = useState(false);
  const [notRecognized, setNotRecognized] = useState(false);
  const [connectionError, setConnectionError] = useState(false);
  const [privacySigned, setPrivacySigned] = useState<boolean | null>(null);

  const loadExpediente = useCallback(
    () =>
      getPublicExpediente(token)
        .then((data) => {
          setExpediente(data);
          setConnectionError(false);
          return data;
        })
        .catch((err) => {
          // Solo una liga inválida o vencida se trata como tal. Un error de red o
          // del servidor (p. ej. mientras despierta) se reintenta solo, sin
          // sacar al cliente de donde iba ni perder lo que capturó.
          if (
            err instanceof ApiError &&
            [401, 403, 404, 410].includes(err.status)
          ) {
            setInvalid(true);
          } else {
            setConnectionError(true);
          }
          return null;
        }),
    [token],
  );

  useEffect(() => {
    loadExpediente();
  }, [loadExpediente]);

  useEffect(() => {
    getPublicPrivacyStatus(token)
      .then((r) => setPrivacySigned(r.signed))
      .catch(() => undefined);
  }, [token]);

  useEffect(() => {
    if (!connectionError) return;
    const timer = setTimeout(() => void loadExpediente(), 5000);
    return () => clearTimeout(timer);
  }, [connectionError, loadExpediente]);

  // El paso también se guarda en el servidor: al abrir la liga en otro equipo se continúa donde se iba.
  const stepTransport = useMemo(
    () => publicDraftTransport(token, "portal-step"),
    [token],
  );
  useEffect(() => {
    if (savedStep) return;
    stepTransport
      .load()
      .then((payload) => {
        if (!payload) return;
        const saved = JSON.parse(payload) as {
          step: number;
          maxReached: number;
        };
        if (saved.step >= 1 && saved.step <= steps.length) {
          setStep(saved.step);
          setMaxReached(Math.max(saved.step, saved.maxReached));
        }
      })
      .catch(() => undefined);
  }, [savedStep, stepTransport]);

  const goTo = (next: number) => {
    const reached = Math.max(maxReached, next);
    setStep(next);
    setMaxReached(reached);
    writeDraft(stepKey, { step: next, maxReached: reached });
    void stepTransport
      .save(JSON.stringify({ step: next, maxReached: reached }))
      .catch(() => undefined);
  };

  // El paso guardado puede ser "Listo" de un envío anterior; si el equipo
  // devolvió o rechazó un documento, el cliente cae en "Documentos" para
  // volver a subirlo.
  const shownStep =
    expediente?.status === "CORRECTIONS_REQUESTED" && step === 5 ? 4 : step;

  if (notRecognized) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-app-bg px-4 text-center">
        <div className="max-w-md">
          <ShieldCheck
            className="mx-auto mb-3 h-8 w-8 text-dark-gold"
            aria-hidden
          />
          <p className="text-sm font-medium text-obsessed">
            Gracias por avisarnos. Desactivamos esta liga.
          </p>
          <p className="mt-2 text-sm text-muted">
            Nadie podrá cargar datos ni documentos en ella. Si esperabas una
            liga de CENTURY 21 Genera, pide a tu asesor que te envíe la
            correcta.
          </p>
        </div>
      </div>
    );
  }

  if (invalid) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-app-bg px-4 text-center">
        <div>
          <p className="text-sm font-medium text-obsessed">
            Esta liga no es válida, ya venció o fue reemplazada por una nueva.
          </p>
          <p className="mt-2 text-sm text-muted">
            Pide a tu asesor una liga nueva.
          </p>
        </div>
      </div>
    );
  }

  if (!expediente) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-app-bg px-4 text-center">
        <div>
          <p className="text-sm text-muted">
            {connectionError
              ? "No pudimos conectarnos. Reintentando en unos segundos…"
              : "Cargando…"}
          </p>
          {connectionError ? (
            <Button
              variant="secondary"
              size="sm"
              className="mt-3"
              onClick={() => void loadExpediente()}
            >
              Reintentar ahora
            </Button>
          ) : null}
        </div>
      </div>
    );
  }

  return (
    <div className="flex min-h-screen flex-col bg-app-bg">
      <header className="border-b border-border bg-card">
        <div className="mx-auto flex max-w-4xl items-center justify-between px-4 py-4 lg:px-8">
          <BrandLogo tone="light" size="sm" />
          <a
            href="https://wa.me/527778005300"
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 text-sm font-medium text-obsessed/70 hover:text-obsessed"
          >
            <HelpCircle className="h-4 w-4" aria-hidden />
            ¿Necesitas ayuda?
          </a>
        </div>
      </header>

      <main className="mx-auto w-full max-w-4xl flex-1 px-4 py-8 lg:px-8 lg:py-10">
        <div className="mb-2 flex flex-wrap items-center gap-3">
          <h1 className="text-2xl font-semibold text-obsessed">
            Expediente {expediente.folio}
          </h1>
          <Badge tone="neutral">Recepción de documentos</Badge>
        </div>
        <p className="max-w-2xl text-sm text-muted">
          No necesitas crear una cuenta. Esta liga es tu acceso personal: no la
          compartas.
        </p>

        {connectionError ? (
          <p className="mt-4 rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">
            Se perdió la conexión por un momento. Lo que capturaste se conserva;
            reintentando…
          </p>
        ) : null}

        <div className="mt-8 rounded-2xl border border-border bg-card p-5">
          <Stepper
            steps={steps}
            currentStep={shownStep}
            maxReachedStep={maxReached}
            onStepClick={goTo}
          />
        </div>

        <PortalSurveys token={token} />
        {expediente.status !== "DRAFT" &&
        expediente.status !== "WAITING_PRIVACY" &&
        privacySigned === false &&
        shownStep !== 2 &&
        shownStep !== 1 ? (
          <div className="mt-6 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-warning-text/30 bg-warning-bg p-4 text-sm text-warning-text">
            <p className="flex items-start gap-2">
              <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0" aria-hidden />
              Falta que firmes tu aviso de privacidad. Puedes hacerlo aquí o en
              nuestra oficina.
            </p>
            <Button variant="secondary" size="sm" onClick={() => goTo(2)}>
              Firmar aviso de privacidad
            </Button>
          </div>
        ) : null}

        <div className="mt-8">
          {shownStep === 1 ? (
            <ConfirmStep
              token={token}
              expediente={expediente}
              onContinue={() => goTo(initialStepFor(expediente.status))}
              onNotRecognized={() => setNotRecognized(true)}
            />
          ) : null}
          {shownStep === 2 ? (
            <PrivacyStep
              token={token}
              onContinue={() => {
                setPrivacySigned(true);
                goTo(
                  privacySigned === false
                    ? initialStepFor(expediente.status)
                    : 3,
                );
              }}
              onSignLater={async () => {
                // CC#44: nadie firma por el titular para poder avanzar; el aviso queda pendiente.
                if (
                  expediente.status === "DRAFT" ||
                  expediente.status === "WAITING_PRIVACY"
                ) {
                  await deferPublicPrivacy(token);
                  await loadExpediente();
                }
                setPrivacySigned(false);
                goTo(3);
              }}
            />
          ) : null}
          {shownStep === 3 ? (
            <ClientDataStep
              token={token}
              personType={expediente.personType}
              asksSuggestedPrice={expediente.operationType !== "RENT"}
              ownersEditable={canEditOwners(expediente)}
              onOwnersChanged={() => void loadExpediente()}
              onContinue={() => goTo(4)}
            />
          ) : null}
          {shownStep === 4 ? (
            <DocumentsStep
              token={token}
              status={expediente.status}
              onSubmitted={async () => {
                await loadExpediente();
                goTo(5);
              }}
            />
          ) : null}
          {shownStep === 5 ? (
            <ConfirmationStep
              token={token}
              expediente={expediente}
              onEditOwners={
                canEditOwners(expediente) ? () => goTo(3) : undefined
              }
              onUploadLater={() => goTo(4)}
            />
          ) : null}
        </div>
      </main>

      <footer className="border-t border-border bg-card px-4 py-4 text-center lg:px-8">
        <BrandFooter className="mx-auto" />
      </footer>
    </div>
  );
}

/** El cliente confirma que la liga es suya antes de ver o cargar nada (evita cargar documentos en el expediente equivocado). */
function ConfirmStep({
  token,
  expediente,
  onContinue,
  onNotRecognized,
}: {
  token: string;
  expediente: PublicExpedienteResponse;
  onContinue: () => void;
  onNotRecognized: () => void;
}) {
  const [confirmingNotMine, setConfirmingNotMine] = useState(false);
  const [reporting, setReporting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const reportNotMine = async () => {
    setReporting(true);
    setError(null);
    try {
      await reportNotRecognized(token);
      onNotRecognized();
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "No pudimos registrar tu aviso. Intenta de nuevo o avisa a tu asesor.",
      );
      setReporting(false);
    }
  };

  return (
    <Card>
      <CardHeader
        title="Confirma que este es tu expediente"
        description="Mostramos los datos parcialmente para proteger tu privacidad."
      />
      <dl className="grid gap-3 text-sm sm:grid-cols-2">
        <div className="rounded-lg bg-app-bg p-3">
          <dt className="text-xs text-muted">Titular(es)</dt>
          <dd className="font-medium text-obsessed">
            {expediente.maskedOwnerName}
          </dd>
        </div>
        <div className="rounded-lg bg-app-bg p-3">
          <dt className="text-xs text-muted">Inmueble</dt>
          <dd className="font-medium text-obsessed">
            {expediente.maskedPropertyAddress || "Sin referencia registrada"}
          </dd>
        </div>
      </dl>
      <p className="mt-4 text-sm text-muted">
        {clientStatusText[expediente.status]}
      </p>
      {confirmingNotMine ? (
        <div
          className="mt-5 rounded-xl border border-warning-text/30 bg-warning-bg p-4"
          role="region"
          aria-label="Confirmar que no reconoces el expediente"
        >
          <p className="text-sm font-medium text-warning-text">
            ¿Seguro que este expediente no es tuyo?
          </p>
          <p className="mt-1 text-sm text-warning-text">
            Desactivaremos esta liga para que nadie cargue datos en ella y tu
            asesor verá tu aviso. Si sí era tuya, tendrá que enviarte una nueva.
          </p>
          {error ? (
            <p
              role="alert"
              className="mt-2 text-sm font-medium text-danger-text"
            >
              {error}
            </p>
          ) : null}
          <div className="mt-3 flex flex-col gap-2 sm:flex-row sm:justify-end">
            <Button
              variant="secondary"
              onClick={() => setConfirmingNotMine(false)}
              disabled={reporting}
            >
              Cancelar
            </Button>
            <Button
              variant="dark"
              onClick={reportNotMine}
              disabled={reporting}
              aria-busy={reporting}
            >
              {reporting ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : null}
              Sí, desactivar esta liga
            </Button>
          </div>
        </div>
      ) : (
        <div className="mt-5 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <p className="flex items-start gap-2 text-sm text-muted">
            <ShieldCheck
              className="mt-0.5 h-4 w-4 shrink-0 text-dark-gold"
              aria-hidden
            />
            Si no reconoces al titular o el inmueble, no continúes: la liga
            podría no ser para ti.
          </p>
          <div className="flex shrink-0 flex-col-reverse gap-2 sm:flex-row">
            <Button
              variant="secondary"
              size="lg"
              onClick={() => setConfirmingNotMine(true)}
            >
              No reconozco este expediente
            </Button>
            <Button size="lg" onClick={onContinue}>
              Sí, es mi expediente
            </Button>
          </div>
        </div>
      )}
    </Card>
  );
}

function PrivacyStep({
  token,
  onContinue,
  onSignLater,
}: {
  token: string;
  onContinue: () => void;
  onSignLater: () => Promise<void>;
}) {
  const [deferring, setDeferring] = useState(false);
  const [mainConsent, setMainConsent] = useState(false);
  const [secondaryConsent, setSecondaryConsent] = useState(false);
  const [signatureDataUrl, setSignatureDataUrl] = useState<string | undefined>(
    undefined,
  );
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleContinue = async () => {
    setSubmitting(true);
    setError(null);
    try {
      await recordPrivacyConsent(
        token,
        mainConsent,
        mainConsent && secondaryConsent,
        signatureDataUrl,
      );
      onContinue();
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "No se pudo registrar tu consentimiento. Intenta de nuevo.",
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex flex-col gap-6">
      <PrivacyNoticeCard />
      <Card>
        <label className="flex items-start gap-3">
          <input
            type="checkbox"
            checked={mainConsent}
            onChange={(e) => {
              // CC#12: aceptar el aviso marca también las finalidades secundarias; quitarlo las desmarca.
              setMainConsent(e.target.checked);
              setSecondaryConsent(e.target.checked);
            }}
            className="mt-0.5 h-4 w-4 shrink-0 rounded border-border accent-[var(--color-c21-dark-gold)]"
          />
          <span className="text-sm text-obsessed">{PRIVACY_CONSENT_TEXT}</span>
        </label>
        <div className="mt-4 border-t border-border pt-4">
          <label className="flex items-start gap-3">
            <input
              type="checkbox"
              checked={secondaryConsent}
              disabled={!mainConsent}
              onChange={(e) => setSecondaryConsent(e.target.checked)}
              className="mt-0.5 h-4 w-4 shrink-0 rounded border-border accent-[var(--color-c21-dark-gold)]"
            />
            <span className="text-sm text-obsessed">
              {PRIVACY_SECONDARY_CONSENT_TEXT}
            </span>
          </label>
          <p className="mt-1.5 pl-7 text-xs text-muted">
            Se marca al aceptar el aviso; puedes desmarcarla si no autorizas
            esas finalidades. No bloquea el proceso.
          </p>
        </div>
        <div className="mt-5 border-t border-border pt-4">
          <p className="mb-2 text-sm font-medium text-obsessed">
            Firma del titular
          </p>
          <SignatureMock
            onSign={setSignatureDataUrl}
            signed={Boolean(signatureDataUrl)}
          />
        </div>
      </Card>
      {error ? <p className="text-sm text-danger-text">{error}</p> : null}
      <div className="flex flex-col-reverse gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="text-xs text-muted sm:max-w-sm">
          <Button
            variant="ghost"
            disabled={submitting || deferring}
            onClick={async () => {
              setDeferring(true);
              setError(null);
              try {
                await onSignLater();
              } catch (err) {
                setError(
                  err instanceof ApiError
                    ? err.message
                    : "No se pudo continuar. Intenta de nuevo.",
                );
              } finally {
                setDeferring(false);
              }
            }}
          >
            {deferring ? (
              <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
            ) : null}
            Firmar después
          </Button>
          <p className="mt-1">
            Si el titular no está presente, continúa sin firmar: el aviso queda
            pendiente y tu asesor le enviará una liga para firmarlo. Nadie debe
            firmar en su nombre.
          </p>
        </div>
        <Button
          size="lg"
          disabled={
            !mainConsent || !signatureDataUrl || submitting || deferring
          }
          onClick={handleContinue}
        >
          {submitting ? (
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
          ) : null}
          Continuar
        </Button>
      </div>
    </div>
  );
}

interface ClientDataDraft {
  email: string;
  phone: string;
  /** CC#51: domicilio para recibir avisos (puede ser distinto de otros domicilios). */
  notificationAddress?: string;
  /** CC#34: valor crudo ("4500000"); "" = vacío. Ausente en borradores anteriores. */
  suggestedPrice?: string;
  civil: Record<
    string,
    Pick<PublicParticipantResponse, "civilStatus" | "maritalRegime"> &
      Partial<Pick<PublicParticipantResponse, "email" | "phone">>
  >;
}

function ClientDataStep({
  token,
  personType,
  asksSuggestedPrice,
  ownersEditable,
  onOwnersChanged,
  onContinue,
}: {
  token: string;
  personType: PublicExpedienteResponse["personType"];
  asksSuggestedPrice: boolean;
  ownersEditable: boolean;
  onOwnersChanged: () => void;
  onContinue: () => void;
}) {
  const [loaded, setLoaded] = useState(false);
  const [email, setEmail] = useState("");
  const [phone, setPhone] = useState("");
  // CC#51: domicilio para avisos del contrato (cláusula de notificaciones).
  const [notificationAddress, setNotificationAddress] = useState("");
  // CC#34: precio de venta sugerido por el cliente (opcional e informativo).
  const [suggestedPrice, setSuggestedPrice] = useState("");
  const [participants, setParticipants] = useState<PublicParticipantResponse[]>(
    [],
  );
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Lo capturado se autoguarda en el servidor (borrador de la liga): sobrevive
  // a recargar la página, a cerrar el navegador o a cambiar de celular.
  const draftKey = `portal:${token}:data`;
  const syncRef = useRef<DraftSync | null>(null);
  const [draftStatus, setDraftStatus] = useState<DraftSaveState>("idle");
  const [draftSavedAt, setDraftSavedAt] = useState<Date | null>(null);
  const [loadAttempt, setLoadAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    const sync = new DraftSync(publicDraftTransport(token, "client-data"), {
      local: sessionDraftStore(draftKey),
      onStateChange: (state, savedAt) => {
        if (!active) return;
        setDraftStatus(state);
        setDraftSavedAt(savedAt);
      },
    });
    syncRef.current = sync;
    Promise.all([
      getClientData(token),
      listPublicParticipants(token),
      sync.restore(),
    ])
      .then(([d, p, payload]) => {
        if (!active) return;
        let draft: ClientDataDraft | null = null;
        try {
          draft = payload ? (JSON.parse(payload) as ClientDataDraft) : null;
        } catch {
          draft = null;
        }
        setEmail(draft?.email ?? d.email ?? "");
        setPhone(draft?.phone ?? d.phone ?? "");
        setNotificationAddress(
          draft?.notificationAddress ?? d.notificationAddress ?? "",
        );
        setSuggestedPrice(
          draft?.suggestedPrice ?? moneyToRaw(d.suggestedPrice),
        );
        // Solo los titulares persona física declaran estado civil aquí.
        const owners =
          personType === "FISICA"
            ? p.filter(
                (participant) =>
                  participant.role === "OWNER" ||
                  participant.role === "CO_OWNER",
              )
            : [];
        setParticipants(
          owners.map((participant) => ({
            ...participant,
            ...(draft?.civil?.[participant.id] ?? {}),
          })),
        );
        setError(null);
        setLoaded(true);
      })
      .catch(() => {
        if (!active) return;
        setError("No pudimos cargar tus datos; reintentando…");
        setTimeout(() => active && setLoadAttempt((n) => n + 1), 4000);
      });
    return () => {
      active = false;
      void sync.flush().finally(() => sync.dispose());
    };
  }, [token, draftKey, loadAttempt, personType]);

  useEffect(() => {
    if (!loaded) return;
    syncRef.current?.schedule(
      JSON.stringify({
        email,
        phone,
        suggestedPrice,
        civil: Object.fromEntries(
          participants.map((p) => [
            p.id,
            {
              civilStatus: p.civilStatus,
              maritalRegime: p.maritalRegime,
              email: p.email,
              phone: p.phone,
            },
          ]),
        ),
        notificationAddress,
      } satisfies ClientDataDraft),
    );
  }, [loaded, email, phone, notificationAddress, suggestedPrice, participants]);

  const setParticipant = (
    id: string,
    patch: Partial<PublicParticipantResponse>,
  ) =>
    setParticipants((prev) =>
      prev.map((p) => (p.id === id ? { ...p, ...patch } : p)),
    );

  const civilStatusMissing =
    personType === "FISICA" && participants.some((p) => !p.civilStatus);
  const suggestedPriceError =
    asksSuggestedPrice && suggestedPrice !== "" && !(Number(suggestedPrice) > 0)
      ? "Escribe un importe mayor a cero o deja el campo vacío."
      : undefined;

  // Corrección de propietarios: se guarda al momento en el servidor, que
  // recalcula qué documentos pedir (p. ej. los del copropietario agregado).
  const [ownerBusy, setOwnerBusy] = useState(false);
  const [ownerError, setOwnerError] = useState<string | null>(null);
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(
    null,
  );
  const [newCoOwner, setNewCoOwner] = useState<string | null>(null);

  const runOwnerChange = async (change: () => Promise<void>) => {
    setOwnerBusy(true);
    setOwnerError(null);
    try {
      await change();
      onOwnersChanged();
    } catch (err) {
      setOwnerError(
        err instanceof ApiError
          ? err.message
          : "No se pudo guardar el cambio. Intenta de nuevo.",
      );
    } finally {
      setOwnerBusy(false);
    }
  };

  const addCoOwner = (fullName: string) =>
    runOwnerChange(async () => {
      const added = await addPublicCoOwner(token, fullName.trim());
      setParticipants((prev) => [...prev, added]);
      setNewCoOwner(null);
    });

  const renameOwner = (id: string, fullName: string) =>
    runOwnerChange(async () => {
      const updated = await renamePublicOwner(token, id, fullName.trim());
      setParticipant(id, { displayName: updated.displayName });
      setRenaming(null);
    });

  const removeCoOwner = (id: string) =>
    runOwnerChange(async () => {
      await removePublicCoOwner(token, id);
      setParticipants((prev) => prev.filter((p) => p.id !== id));
    });

  const handleContinue = async () => {
    setSubmitting(true);
    setError(null);
    try {
      await updateClientData(
        token,
        asksSuggestedPrice
          ? {
              email,
              phone,
              notificationAddress: notificationAddress.trim(),
              suggestedPrice: suggestedPrice || null,
              clearSuggestedPrice: suggestedPrice === "",
            }
          : { email, phone, notificationAddress: notificationAddress.trim() },
      );
      for (const p of participants) {
        if (p.civilStatus) {
          await declareCivilStatus(
            token,
            p.id,
            p.civilStatus,
            p.civilStatus === "CASADO" ? p.maritalRegime : null,
          );
        }
        // CC#51: el contacto queda en los datos de cada persona para el contrato.
        // El titular principal usa el correo y teléfono de arriba si no captura otros.
        const personEmail =
          p.email?.trim() || (p.role === "OWNER" ? email.trim() : "");
        const personPhone =
          p.phone?.trim() || (p.role === "OWNER" ? phone.trim() : "");
        if (personEmail || personPhone) {
          await declareParticipantContact(
            token,
            p.id,
            personEmail || null,
            personPhone || null,
          );
        }
      }
      await syncRef.current?.clear();
      onContinue();
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "No se pudo guardar tu información. Intenta de nuevo.",
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Card>
      <CardHeader
        title="Tus datos"
        description="Los usamos para avisarte del avance de tu expediente, saber qué documentos pedirte y preparar tu contrato."
      />
      {!loaded ? (
        <p className="text-sm text-muted">{error ?? "Cargando…"}</p>
      ) : (
        <div className="flex flex-col gap-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-xs font-medium tracking-wide text-muted uppercase">
                Correo electrónico
              </label>
              <input
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="tu@correo.com"
                className="w-full rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-medium tracking-wide text-muted uppercase">
                Teléfono
              </label>
              <input
                type="tel"
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                placeholder="777 000 0000"
                className="w-full rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
              />
            </div>
            <div className="sm:col-span-2">
              <label
                htmlFor="notification-address"
                className="mb-1 block text-xs font-medium tracking-wide text-muted uppercase"
              >
                Domicilio para recibir avisos
              </label>
              <textarea
                id="notification-address"
                value={notificationAddress}
                onChange={(e) => setNotificationAddress(e.target.value)}
                rows={2}
                maxLength={500}
                placeholder="Calle, número, colonia, municipio, estado y código postal"
                className="w-full rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
              />
              <p className="mt-1 text-xs text-muted">
                Es donde te harán llegar los avisos del contrato. Puede ser
                distinto del domicilio del inmueble o del de tu identificación.
              </p>
            </div>
          </div>

          {asksSuggestedPrice ? (
            <div className="border-t border-border pt-4">
              <MoneyInput
                label="Precio de venta sugerido por el cliente (opcional)"
                placeholder="$0"
                value={suggestedPrice}
                onChange={setSuggestedPrice}
                error={suggestedPriceError}
                hint="Importe en pesos mexicanos (MXN). Puedes dejarlo vacío."
                containerClassName="sm:max-w-sm"
              />
              <p className="mt-2 text-xs text-muted">
                Este precio es únicamente informativo y no establece el precio
                de publicación ni el precio definitivo de venta del inmueble.
              </p>
            </div>
          ) : null}

          {personType === "FISICA" && participants.length > 0 ? (
            <div className="border-t border-border pt-4">
              <p className="text-sm font-medium text-obsessed">
                Propietarios: estado civil y contacto
              </p>
              <p className="mb-3 text-xs text-muted">
                Indica los datos de cada persona; se usan en su contrato. Si
                alguno está casado se le pedirá su acta de matrimonio.
                {ownersEditable
                  ? " Si falta o sobra un propietario, o un nombre está mal, corrígelo aquí: te pediremos los documentos que hagan falta."
                  : ""}
              </p>
              <div className="flex flex-col gap-3">
                {participants.map((p) => (
                  <div
                    key={p.id}
                    className="grid gap-2 rounded-lg border border-border p-3 sm:grid-cols-3 sm:items-center"
                  >
                    {renaming?.id === p.id ? (
                      <div className="flex flex-col gap-2 sm:col-span-3 sm:flex-row sm:items-center">
                        <input
                          autoFocus
                          value={renaming.name}
                          onChange={(e) =>
                            setRenaming({ id: p.id, name: e.target.value })
                          }
                          placeholder="Nombre completo correcto"
                          className="flex-1 rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
                        />
                        <div className="flex gap-2">
                          <Button
                            size="sm"
                            disabled={!renaming.name.trim() || ownerBusy}
                            onClick={() =>
                              void renameOwner(p.id, renaming.name)
                            }
                          >
                            Guardar
                          </Button>
                          <Button
                            variant="secondary"
                            size="sm"
                            disabled={ownerBusy}
                            onClick={() => setRenaming(null)}
                          >
                            Cancelar
                          </Button>
                        </div>
                      </div>
                    ) : null}
                    <div className="flex items-center justify-between gap-2">
                      <div className="min-w-0">
                        <span className="block text-sm font-medium text-obsessed">
                          {p.displayName}
                        </span>
                        <span className="text-xs text-muted">
                          {participantRoleLabels[p.role]}
                        </span>
                      </div>
                      {ownersEditable && renaming?.id !== p.id ? (
                        <div className="flex shrink-0 gap-1">
                          <button
                            type="button"
                            title="Corregir nombre"
                            aria-label={`Corregir nombre de ${p.displayName}`}
                            disabled={ownerBusy}
                            onClick={() => setRenaming({ id: p.id, name: "" })}
                            className="rounded-md p-1.5 text-muted hover:bg-app-bg hover:text-obsessed"
                          >
                            <Pencil className="h-4 w-4" aria-hidden />
                          </button>
                          {p.role === "CO_OWNER" ? (
                            <button
                              type="button"
                              title="Quitar copropietario"
                              aria-label={`Quitar a ${p.displayName}`}
                              disabled={ownerBusy}
                              onClick={() => void removeCoOwner(p.id)}
                              className="rounded-md p-1.5 text-muted hover:bg-danger-bg hover:text-danger-text"
                            >
                              <Trash2 className="h-4 w-4" aria-hidden />
                            </button>
                          ) : null}
                        </div>
                      ) : null}
                    </div>
                    <select
                      value={p.civilStatus ?? ""}
                      onChange={(e) =>
                        setParticipant(p.id, {
                          civilStatus: (e.target.value ||
                            null) as BackendCivilStatus | null,
                        })
                      }
                      className="rounded-lg border border-border bg-card px-3 py-2 text-sm"
                    >
                      <option value="">Estado civil…</option>
                      {Object.entries(civilStatusLabels).map(([v, l]) => (
                        <option key={v} value={v}>
                          {l}
                        </option>
                      ))}
                    </select>
                    {p.civilStatus === "CASADO" ? (
                      <select
                        value={p.maritalRegime ?? ""}
                        onChange={(e) =>
                          setParticipant(p.id, {
                            maritalRegime: (e.target.value ||
                              null) as BackendMaritalRegime | null,
                          })
                        }
                        className="rounded-lg border border-border bg-card px-3 py-2 text-sm"
                      >
                        <option value="">Régimen (si lo sabes)…</option>
                        {Object.entries(maritalRegimeLabels).map(([v, l]) => (
                          <option key={v} value={v}>
                            {l}
                          </option>
                        ))}
                      </select>
                    ) : null}
                    {/* CC#51: contacto de cada persona (el titular principal puede dejarlo igual al de arriba). */}
                    {p.role !== "OWNER" ? (
                      <div className="grid gap-2 sm:col-span-3 sm:grid-cols-2">
                        <input
                          type="email"
                          aria-label={`Correo electrónico de ${p.displayName}`}
                          value={p.email ?? ""}
                          onChange={(e) =>
                            setParticipant(p.id, { email: e.target.value })
                          }
                          placeholder={`Correo de ${p.displayName}`}
                          className="rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
                        />
                        <input
                          type="tel"
                          aria-label={`Teléfono de ${p.displayName}`}
                          value={p.phone ?? ""}
                          onChange={(e) =>
                            setParticipant(p.id, { phone: e.target.value })
                          }
                          placeholder={`Teléfono de ${p.displayName}`}
                          className="rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
                        />
                      </div>
                    ) : null}
                  </div>
                ))}
              </div>
              {ownersEditable ? (
                newCoOwner === null ? (
                  <Button
                    variant="secondary"
                    size="sm"
                    className="mt-3"
                    disabled={ownerBusy}
                    onClick={() => setNewCoOwner("")}
                  >
                    <Plus className="h-4 w-4" aria-hidden />
                    Agregar copropietario
                  </Button>
                ) : (
                  <div className="mt-3 flex flex-col gap-2 rounded-lg border border-gold/40 p-3 sm:flex-row sm:items-center">
                    <input
                      autoFocus
                      value={newCoOwner}
                      onChange={(e) => setNewCoOwner(e.target.value)}
                      placeholder="Nombre completo del copropietario"
                      className="flex-1 rounded-lg border border-border bg-card px-3 py-2 text-sm outline-none focus:border-gold"
                    />
                    <div className="flex gap-2">
                      <Button
                        size="sm"
                        disabled={!newCoOwner.trim() || ownerBusy}
                        onClick={() => void addCoOwner(newCoOwner)}
                      >
                        {ownerBusy ? (
                          <Loader2
                            className="h-4 w-4 animate-spin"
                            aria-hidden
                          />
                        ) : null}
                        Agregar
                      </Button>
                      <Button
                        variant="secondary"
                        size="sm"
                        disabled={ownerBusy}
                        onClick={() => setNewCoOwner(null)}
                      >
                        Cancelar
                      </Button>
                    </div>
                  </div>
                )
              ) : null}
              {ownerError ? (
                <p className="mt-2 text-sm text-danger-text">{ownerError}</p>
              ) : null}
            </div>
          ) : null}

          {error ? <p className="text-sm text-danger-text">{error}</p> : null}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-col gap-1">
              <SaveStatus status={draftStatus} lastSavedAt={draftSavedAt} />
              <p className="text-xs text-muted">
                Guardar tus datos no equivale a aceptar ni firmar el aviso de
                privacidad.
              </p>
            </div>
            <Button
              size="lg"
              disabled={
                !email.trim() ||
                !phone.trim() ||
                !notificationAddress.trim() ||
                civilStatusMissing ||
                Boolean(suggestedPriceError) ||
                submitting
              }
              onClick={handleContinue}
            >
              {submitting ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : null}
              Continuar
            </Button>
          </div>
        </div>
      )}
    </Card>
  );
}

function DocumentsStep({
  token,
  status,
  onSubmitted,
}: {
  token: string;
  status: PublicExpedienteResponse["status"];
  onSubmitted: () => Promise<void>;
}) {
  const [documents, setDocuments] = useState<PublicDocumentResponse[] | null>(
    null,
  );
  const [participants, setParticipants] = useState<PublicParticipantResponse[]>(
    [],
  );
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  // Control de Cambios #3: antes de la primera carga se explica cómo preparar los documentos.
  const preparedKey = `portal:${token}:prepared`;
  const [prepared, setPrepared] = useState(
    () => readDraft<boolean>(preparedKey) === true,
  );

  const load = useCallback(() => {
    listPublicDocuments(token)
      .then(setDocuments)
      .catch(() => undefined);
  }, [token]);

  useEffect(() => {
    load();
    listPublicParticipants(token)
      .then(setParticipants)
      .catch(() => undefined);
    const timer = setInterval(load, 6000);
    return () => clearInterval(timer);
  }, [load, token]);

  const names = Object.fromEntries(
    participants.map((p) => [p.id, p.displayName]),
  );
  // Lo que el asesor dejó para después (y aún no se sube) no impide enviar lo demás.
  const isLater = (d: PublicDocumentResponse) =>
    d.required &&
    (d.deferred || Boolean(d.exception) || Boolean(d.markedPending)) &&
    d.status === "PENDING";
  const later = (documents ?? []).filter(isLater);
  const now = (documents ?? []).filter((d) => !isLater(d));
  const required = now.filter((d) => d.required);
  // Solo se le pide corregir al cliente lo que el equipo devolvió o lo que de verdad no se pudo leer.
  const toFix = (documents ?? []).filter(
    (d) =>
      d.status === "RETURNED" ||
      d.status === "REJECTED" ||
      d.qualityIssue ||
      d.updateRequestNote,
  );
  const [savedNotice, setSavedNotice] = useState(false);
  const allRequiredUploaded =
    documents !== null && required.every((d) => d.status !== "PENDING");
  // CC#37: qué falta para poder enviar (los que el asesor dejó para después no cuentan).
  const missing = required.filter((d) => d.status === "PENDING");
  const canSubmit = status === "WAITING_DOCUMENTS";
  const anyUploaded = (documents ?? []).some((d) => d.currentVersionNumber > 0);

  const handleSubmit = async () => {
    setSubmitting(true);
    setError(null);
    try {
      await submitDocuments(token);
      await onSubmitted();
    } catch (err) {
      setError(
        err instanceof ApiError
          ? err.message
          : "No se pudo enviar tu documentación. Intenta de nuevo.",
      );
    } finally {
      setSubmitting(false);
    }
  };

  if (documents !== null && !prepared && !anyUploaded) {
    return (
      <PrepareDocuments
        onContinue={() => {
          writeDraft(preparedKey, true);
          setPrepared(true);
          // Control de Cambios #28, punto de contacto 2 (si está activo, aparece la encuesta en el portal).
          markDocumentPrepDone(token)
            .then(() =>
              window.dispatchEvent(new Event("portal-surveys-refresh")),
            )
            .catch(() => undefined);
        }}
      />
    );
  }

  return (
    <div className="flex flex-col gap-6">
      {toFix.length > 0 ? (
        <div className="flex items-start gap-2 rounded-2xl border border-warning-text/30 bg-warning-bg p-4 text-sm text-warning-text">
          <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0" aria-hidden />
          <p>
            {toFix.length === 1
              ? "Hay 1 documento que necesitamos que corrijas o actualices."
              : `Hay ${toFix.length} documentos que necesitamos que corrijas o actualices.`}{" "}
            Abajo te decimos cuál y por qué.
          </p>
        </div>
      ) : null}

      <Card>
        <CardHeader
          title="Documentos"
          description="Sube una foto (vertical u horizontal, que se lea) o el PDF de cada documento. Puedes subir varios archivos si tiene varias páginas. Fotos del iPhone (HEIC) también funcionan."
        />
        {documents === null ? (
          <p className="text-sm text-muted">Cargando…</p>
        ) : (
          <DocumentGroups
            token={token}
            documents={now}
            participants={participants}
            onUploaded={load}
          />
        )}
      </Card>

      {later.length > 0 ? (
        <Card>
          <CardHeader
            title="Puedes subirlos después"
            description="Tu asesor no los necesita todavía: súbelos cuando los tengas, desde esta misma liga. No impiden que envíes lo de arriba."
          />
          <DocumentGroups
            token={token}
            documents={later}
            participants={participants}
            onUploaded={load}
          />
        </Card>
      ) : null}

      {/* CC#33: fotos del inmueble en el mismo flujo; son opcionales y no bloquean el envío. */}
      <PropertyPhotosCard token={token} />

      <Card>
        <div className="flex items-start gap-3">
          <MapPin
            className="mt-0.5 h-5 w-5 shrink-0 text-dark-gold"
            aria-hidden
          />
          <div>
            <p className="text-sm font-medium text-obsessed">
              ¿No tienes tus documentos a la mano o no puedes subirlos?
            </p>
            <p className="mt-1 text-sm text-muted">
              Puedes acudir a nuestra oficina con tus documentos originales y
              nosotros los escaneamos por ti. También puedes pedirle ayuda a tu
              asesor.
            </p>
            <p className="mt-2 text-sm font-medium text-obsessed">
              {ORG_OFFICE_ADDRESS}
            </p>
            <a
              href={ORG_OFFICE_MAPS_URL}
              target="_blank"
              rel="noopener noreferrer"
              className="mt-1 inline-flex items-center gap-1.5 text-sm font-medium text-dark-gold hover:underline"
            >
              Ver ubicación en el mapa
            </a>
          </div>
        </div>
      </Card>

      {/* CC#37: instrucciones visibles durante la carga. */}
      {canSubmit ? (
        <Card>
          <div className="flex items-start gap-3">
            <HelpCircle
              className="mt-0.5 h-5 w-5 shrink-0 text-dark-gold"
              aria-hidden
            />
            <div className="text-sm">
              <p className="font-medium text-obsessed">
                ¿Te falta algún documento o no sabes cómo continuar?
              </p>
              <p className="mt-1 text-muted">
                Si por alguna razón no cuentas con uno de los documentos
                solicitados, contacta a tu asesor para que te indique cómo
                continuar.
              </p>
              <p className="mt-1 text-muted">
                Subir los archivos no significa que ya los hayas enviado. Para
                completar la entrega, presiona &apos;Enviar documentos&apos;
                cuando el botón esté habilitado y espera la confirmación del
                sistema. Si guardas tu avance para continuar después, tus
                archivos se conservan, pero eso no equivale a confirmar el
                envío.
              </p>
            </div>
          </div>
        </Card>
      ) : null}

      {error ? (
        <p
          role="alert"
          className="rounded-xl bg-danger-bg px-4 py-3 text-sm text-danger-text"
        >
          {error} Los archivos que ya subiste se conservan.
        </p>
      ) : null}
      {/* Control de Cambios #5: cada archivo se guarda al subirlo; el cliente puede salir y volver con la misma liga. */}
      {savedNotice ? (
        <div className="flex items-start gap-2 rounded-2xl border border-success-text/30 bg-success-bg p-4 text-sm text-success-text">
          <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0" aria-hidden />
          <p>
            Tu avance quedó guardado:{" "}
            {(documents ?? []).filter((d) => d.currentVersionNumber > 0).length}{" "}
            documento(s) recibido(s). Puedes cerrar esta página y continuar
            después desde esta misma liga; no se pierde nada de lo que ya
            subiste.
          </p>
        </div>
      ) : null}
      {canSubmit ? (
        <div className="flex flex-col gap-4 rounded-2xl border border-border bg-card p-4 sm:flex-row sm:items-end sm:justify-between">
          {/* CC#37: "Guardar avance" no envía nada; "Enviar documentos" es la entrega. */}
          <div className="flex flex-col gap-1.5">
            <Button variant="secondary" onClick={() => setSavedNotice(true)}>
              Guardar avance y continuar después
            </Button>
            <p className="text-xs text-muted">
              Conserva lo que subiste; todavía no se envía.
            </p>
          </div>
          <div className="flex flex-col gap-2 sm:items-end">
            {documents !== null && missing.length > 0 ? (
              <div
                className="rounded-lg bg-app-bg px-3 py-2 text-sm text-obsessed sm:max-w-md"
                role="status"
              >
                <p className="font-medium">
                  {missing.length === 1
                    ? "Falta 1 documento para poder enviar:"
                    : `Faltan ${missing.length} documentos para poder enviar:`}
                </p>
                <ul className="ml-5 mt-1 list-disc text-muted">
                  {missing.map((d) => (
                    <li key={d.id}>
                      {d.customName ?? documentTypeLabel(d.type)}
                      {d.participantId && names[d.participantId]
                        ? ` — ${names[d.participantId]}`
                        : ""}
                    </li>
                  ))}
                </ul>
                <p className="mt-1 text-xs text-muted">
                  Si no cuentas con alguno, contacta a tu asesor
                  {later.length > 0
                    ? '. Los de "Puedes subirlos después" no impiden enviar'
                    : ""}
                  .
                </p>
              </div>
            ) : null}
            <Button
              size="lg"
              variant={allRequiredUploaded ? "primary" : "ghost"}
              className={
                allRequiredUploaded
                  ? "w-full sm:w-auto"
                  : "w-full border border-border bg-app-bg text-obsessed/70 sm:w-auto"
              }
              disabled={!allRequiredUploaded || submitting}
              aria-disabled={!allRequiredUploaded || submitting}
              onClick={handleSubmit}
            >
              {submitting ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : null}
              {submitting ? "Enviando documentos…" : "Enviar documentos"}
            </Button>
          </div>
        </div>
      ) : (
        <p className="text-right text-sm text-muted">
          Tu documentación ya fue enviada. Si corriges un documento, nuestro
          equipo lo revisará automáticamente; no necesitas volver a enviar.
        </p>
      )}
    </div>
  );
}

/**
 * CC#50: los documentos se agrupan por persona y al final los de la propiedad, cada grupo con un
 * título grande y distinto de los nombres de documento, para que se vea a quién corresponde cada uno.
 */
function DocumentGroups({
  token,
  documents,
  participants,
  onUploaded,
}: {
  token: string;
  documents: PublicDocumentResponse[];
  participants: PublicParticipantResponse[];
  onUploaded: () => void;
}) {
  const known = new Set(participants.map((p) => p.id));
  const groups = [
    ...participants.map((p) => ({
      key: p.id,
      kind: "person" as const,
      title: p.displayName,
      subtitle: participantRoleLabels[p.role],
      docs: documents.filter((d) => d.participantId === p.id),
    })),
    {
      key: "property",
      kind: "property" as const,
      title: "Inmueble",
      subtitle: undefined,
      docs: documents.filter(
        (d) => !d.participantId || !known.has(d.participantId),
      ),
    },
  ].filter((g) => g.docs.length > 0);

  return (
    <div className="flex flex-col gap-7">
      {groups.map((g) => {
        const pending = g.docs.filter((d) => d.status === "PENDING").length;
        return (
          <section key={g.key} aria-labelledby={`public-docs-${g.key}`}>
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border-l-4 border-gold bg-app-bg px-3 py-2.5 sm:px-4">
              <div className="flex min-w-0 items-center gap-3">
                <span
                  className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-gold/25 text-dark-gold"
                  aria-hidden
                >
                  {g.kind === "person" ? (
                    <UserRound className="h-5 w-5" />
                  ) : (
                    <Home className="h-5 w-5" />
                  )}
                </span>
                <div className="min-w-0">
                  <p className="text-[11px] font-semibold uppercase tracking-wider text-muted">
                    {g.kind === "person"
                      ? `Documentos de la persona${g.subtitle ? ` · ${g.subtitle}` : ""}`
                      : "Documentos de la propiedad"}
                  </p>
                  <h3
                    id={`public-docs-${g.key}`}
                    className="break-words text-lg font-semibold leading-snug text-obsessed"
                  >
                    {g.title}
                  </h3>
                </div>
              </div>
              <span
                className={`inline-flex items-center rounded-full px-2.5 py-1 text-xs font-semibold ${
                  pending > 0
                    ? "bg-warning-bg text-warning-text"
                    : "bg-success-bg text-success-text"
                }`}
              >
                {pending > 0 ? `${pending} por subir` : "Todo subido"}
              </span>
            </div>
            <div className="flex flex-col gap-3">
              {g.docs.map((doc) => (
                <PublicDocumentRow
                  key={doc.id}
                  token={token}
                  document={doc}
                  onUploaded={onUploaded}
                />
              ))}
            </div>
          </section>
        );
      })}
    </div>
  );
}

/** Pantalla previa a la carga (Control de Cambios #3): qué formato y qué calidad se necesitan. */
/** CC#33: el cliente agrega fotos de su inmueble; quedan en el expediente, separadas de sus documentos. */
function PropertyPhotosCard({ token }: { token: string }) {
  const [data, setData] = useState<PhotosResponse | null>(null);
  useEffect(() => {
    listPublicPhotos(token)
      .then(setData)
      .catch(() => undefined);
  }, [token]);
  if (!data) return null;
  return (
    <Card>
      <CardHeader
        title="Fotografías de la propiedad (opcional)"
        description="Si quieres, agrega fotos de tu inmueble para que tu asesor las revise. No sustituyen a tus documentos, no son obligatorias y no se publican por subirlas: tu asesor decide cuáles usar."
      />
      <PhotoPicker
        limits={data.limits}
        buttonLabel="Agregar fotos de mi propiedad"
        onUpload={async (files, onProgress) =>
          setData(await uploadPublicPhotos(token, files, onProgress))
        }
      />
      {data.photos.length > 0 ? (
        <div className="mt-4">
          <p className="mb-2 text-sm font-medium text-obsessed">
            {data.photos.length === 1
              ? "1 foto guardada"
              : `${data.photos.length} fotos guardadas`}{" "}
            · se conservan si sales y vuelves con esta liga
          </p>
          <ul className="grid grid-cols-3 gap-2 sm:grid-cols-6">
            {data.photos.map((photo) => (
              <li key={photo.id}>
                {/* eslint-disable-next-line @next/next/no-img-element */}
                <img
                  src={photo.url ?? ""}
                  alt={photo.originalFilename ?? "Foto"}
                  loading="lazy"
                  className="aspect-square w-full rounded-lg object-cover"
                />
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </Card>
  );
}

function PrepareDocuments({ onContinue }: { onContinue: () => void }) {
  const [read, setRead] = useState(false);
  const tips = [
    {
      icon: FileText,
      text: (
        <>
          Puedes subir tus archivos en <strong>PDF o fotografía</strong> (JPG o
          PNG). Las fotos del iPhone también funcionan.
        </>
      ),
    },
    {
      icon: ScanLine,
      text: (
        <>
          Los documentos deben estar{" "}
          <strong>bien escaneados o fotografiados</strong>: completos, sin
          cortes, sombras ni partes borrosas.
        </>
      ),
    },
    {
      icon: CheckCircle2,
      text: (
        <>
          Asegúrate de que el texto se <strong>lea con claridad</strong>.
        </>
      ),
    },
    {
      icon: Bot,
      text: (
        <>
          Nuestra{" "}
          <strong>inteligencia artificial revisará automáticamente</strong> cada
          documento.
        </>
      ),
    },
    {
      icon: AlertTriangle,
      text: (
        <>
          Si un documento no cumple, <strong>te avisaremos aquí</strong> para
          que lo vuelvas a subir.
        </>
      ),
      warn: true,
    },
  ];
  return (
    <Card>
      <CardHeader
        title="Antes de continuar, prepara tus documentos"
        description="Tenerlos a la mano te ahorra tiempo. Puedes subirlos poco a poco: lo que subas se guarda."
      />
      <ul className="flex flex-col gap-3">
        {tips.map(({ icon: Icon, text, warn }, i) => (
          <li
            key={i}
            className="flex items-start gap-3 rounded-xl bg-app-bg p-3 text-sm text-obsessed"
          >
            <Icon
              className={`mt-0.5 h-5 w-5 shrink-0 ${warn ? "text-warning-text" : "text-dark-gold"}`}
              aria-hidden
            />
            <span>{text}</span>
          </li>
        ))}
      </ul>
      <label className="mt-5 flex items-start gap-2 text-sm text-obsessed">
        <input
          type="checkbox"
          className="mt-0.5 h-4 w-4 shrink-0 rounded border-border accent-[var(--color-c21-dark-gold)]"
          checked={read}
          onChange={(e) => setRead(e.target.checked)}
        />
        Leí las recomendaciones.
      </label>
      <div className="mt-4 flex justify-end">
        <Button size="lg" disabled={!read} onClick={onContinue}>
          Ya tengo mis documentos listos — Continuar
        </Button>
      </div>
    </Card>
  );
}

const clientDocStatus: Record<
  PublicDocumentResponse["status"],
  { text: string; tone: "neutral" | "info" | "warning" | "success" | "danger" }
> = {
  PENDING: { text: "Pendiente", tone: "neutral" },
  UPLOADED: { text: "Recibido, verificando", tone: "info" },
  READY_FOR_REVIEW: { text: "Recibido, en revisión", tone: "info" },
  ACCEPTED: { text: "Aceptado", tone: "success" },
  RETURNED: { text: "Necesita corrección", tone: "warning" },
  REJECTED: { text: "Rechazado", tone: "danger" },
  REPLACED: { text: "Reemplazado", tone: "neutral" },
  NOT_APPLICABLE: { text: "No se requiere", tone: "neutral" },
};

function PublicDocumentRow({
  token,
  document: doc,
  participantName,
  onUploaded,
}: {
  token: string;
  document: PublicDocumentResponse;
  participantName?: string;
  onUploaded: () => void;
}) {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [uploading, setUploading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [justUploaded, setJustUploaded] = useState(false);
  const [progress, setProgress] = useState<number | null>(null);
  // Control de Cambios #13: el cliente elige qué comprobante de domicilio entrega antes de subirlo.
  const isProofOfAddress = doc.type === "PROOF_OF_ADDRESS";
  const [proofKind, setProofKind] = useState<string>(
    doc.addressProofKind ?? "",
  );

  const handleFileSelected = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const files = e.target.files;
    if (!files || files.length === 0) return;
    setUploading(true);
    setError(null);
    setProgress(null);
    try {
      await uploadPublicDocumentVersion(
        token,
        doc.id,
        Array.from(files),
        (p) => setProgress(p.percent),
        isProofOfAddress ? proofKind : null,
      );
      setJustUploaded(true);
      onUploaded();
    } catch (err) {
      setError(
        err instanceof ApiError || err instanceof UploadValidationError
          ? err.message
          : "No se pudo subir el archivo. Revisa tu conexión e intenta de nuevo.",
      );
    } finally {
      setUploading(false);
      setProgress(null);
      if (fileInputRef.current) fileInputRef.current.value = "";
    }
  };

  const status = clientDocStatus[doc.status];
  const needsFix =
    doc.status === "RETURNED" ||
    doc.status === "REJECTED" ||
    Boolean(doc.qualityIssue) ||
    Boolean(doc.updateRequestNote);
  // Ya aceptado solo se vuelve a subir si se pidió una versión actualizada (Control de Cambios #10).
  const canUpload =
    (doc.status !== "ACCEPTED" || Boolean(doc.updateRequestNote)) &&
    doc.status !== "NOT_APPLICABLE";

  return (
    <div
      className={`rounded-lg border p-3 ${needsFix ? "border-warning-text/40" : "border-border"}`}
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <span className="break-words text-[15px] font-medium text-obsessed">
            {doc.customName ?? documentTypeLabel(doc.type)}
          </span>
          {participantName ? (
            <span className="text-sm text-muted"> — {participantName}</span>
          ) : null}
          {!doc.required ? (
            <span className="ml-2 text-xs text-muted">(opcional)</span>
          ) : null}
          {doc.required &&
          (doc.deferred || doc.exception || doc.markedPending) &&
          doc.status === "PENDING" ? (
            <span className="ml-2 text-xs text-muted">(cuando lo tengas)</span>
          ) : null}
        </div>
        <div className="flex items-center gap-2">
          {doc.processing ? (
            <Badge tone="info">
              <Loader2 className="h-3 w-3 animate-spin" aria-hidden />{" "}
              Verificando el archivo
            </Badge>
          ) : (
            <Badge tone={status.tone}>{status.text}</Badge>
          )}
          <input
            ref={fileInputRef}
            type="file"
            accept={ACCEPTED_FILE_TYPES}
            multiple
            className="hidden"
            onChange={handleFileSelected}
          />
          {canUpload ? (
            <Button
              variant="secondary"
              size="sm"
              onClick={() => fileInputRef.current?.click()}
              disabled={uploading || (isProofOfAddress && !proofKind)}
              title={
                isProofOfAddress && !proofKind
                  ? "Primero elige qué comprobante vas a subir"
                  : undefined
              }
            >
              {uploading ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : (
                <Upload className="h-4 w-4" aria-hidden />
              )}
              {uploading
                ? progress !== null && progress < 100
                  ? `Subiendo ${progress}%`
                  : "Preparando…"
                : doc.currentVersionNumber > 0
                  ? "Subir de nuevo"
                  : "Subir"}
            </Button>
          ) : null}
        </div>
      </div>
      {isProofOfAddress && canUpload ? (
        <div className="mt-2 rounded-md bg-app-bg px-3 py-2 text-sm">
          <p className="font-medium text-obsessed">
            Documentos aceptados como comprobante de domicilio:
          </p>
          <ul className="ml-5 mt-1 list-disc text-muted">
            {ADDRESS_PROOF_KINDS.map((k) => (
              <li key={k}>{ADDRESS_PROOF_KIND_LABELS[k]}</li>
            ))}
          </ul>
          <label className="mt-2 flex flex-col gap-1">
            <span className="text-xs font-medium text-obsessed">
              ¿Cuál vas a subir?
            </span>
            <select
              value={proofKind}
              onChange={(e) => setProofKind(e.target.value)}
              className="min-h-10 rounded-lg border border-border bg-card px-3 text-sm text-obsessed"
            >
              <option value="">Elige uno…</option>
              {ADDRESS_PROOF_KINDS.map((k) => (
                <option key={k} value={k}>
                  {ADDRESS_PROOF_KIND_LABELS[k]}
                </option>
              ))}
            </select>
          </label>
        </div>
      ) : null}
      {isProofOfAddress && !canUpload && doc.addressProofKind ? (
        <p className="mt-1 text-xs text-muted">
          Entregaste: {ADDRESS_PROOF_KIND_LABELS[doc.addressProofKind]}
        </p>
      ) : null}
      {doc.status === "RETURNED" || doc.status === "REJECTED" ? (
        <p className="mt-2 rounded-md bg-warning-bg px-3 py-2 text-sm text-warning-text">
          <strong>Qué corregir:</strong>{" "}
          {label(returnReasonLabels, doc.correctionReasonCode)}
          {doc.correctionComment ? ` — ${doc.correctionComment}` : ""}
        </p>
      ) : null}
      {doc.qualityIssue ? (
        <p className="mt-2 rounded-md bg-warning-bg px-3 py-2 text-sm text-warning-text">
          <strong>El archivo no se pudo leer:</strong> {doc.qualityIssue}
        </p>
      ) : null}
      {doc.updateRequestNote ? (
        <p className="mt-2 rounded-md bg-warning-bg px-3 py-2 text-sm text-warning-text">
          <strong>Necesitamos una versión actualizada:</strong>{" "}
          {doc.updateRequestNote}. La que ya nos diste se conserva.
        </p>
      ) : null}
      {uploading && progress !== null ? (
        <div
          className="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-app-bg"
          aria-hidden
        >
          <div
            className="h-full bg-gold transition-all"
            style={{ width: `${progress}%` }}
          />
        </div>
      ) : null}
      {doc.looksLikeWrongDocument &&
      !doc.qualityIssue &&
      doc.status !== "RETURNED" &&
      doc.status !== "REJECTED" ? (
        <p className="mt-2 rounded-md bg-app-bg px-3 py-2 text-xs text-muted">
          Recibimos tu archivo. Nuestro equipo confirmará que sea tu{" "}
          {doc.customName ?? documentTypeLabel(doc.type)}; si hiciera falta
          otro, te avisaremos aquí.
        </p>
      ) : null}
      {justUploaded && !error && !doc.qualityIssue ? (
        <p className="mt-2 flex items-center gap-1.5 text-xs text-success-text">
          <CheckCircle2 className="h-3.5 w-3.5" aria-hidden /> Archivo recibido.
          La verificación sigue en segundo plano: puedes continuar con los demás
          documentos.
        </p>
      ) : null}
      {error ? <p className="mt-2 text-sm text-danger-text">{error}</p> : null}
    </div>
  );
}

function ConfirmationStep({
  token,
  expediente,
  onEditOwners,
  onUploadLater,
}: {
  token: string;
  expediente: PublicExpedienteResponse;
  onEditOwners?: () => void;
  onUploadLater: () => void;
}) {
  // Documentos que el asesor dejó para después: se le recuerdan al cliente aquí.
  const [laterCount, setLaterCount] = useState(0);
  const [updateCount, setUpdateCount] = useState(0);
  useEffect(() => {
    listPublicDocuments(token)
      .then((docs) => {
        setLaterCount(
          docs.filter(
            (d) =>
              d.required &&
              (d.deferred || d.exception || d.markedPending) &&
              d.status === "PENDING",
          ).length,
        );
        setUpdateCount(docs.filter((d) => d.updateRequestNote).length);
      })
      .catch(() => undefined);
  }, [token]);

  return (
    <Card>
      <CardHeader title="Estado de tu trámite" />
      <p className="text-sm text-obsessed">
        {clientStatusText[expediente.status]}
      </p>
      {updateCount > 0 ? (
        <div className="mt-4 rounded-xl border border-warning-text/30 bg-warning-bg p-4">
          <p className="text-sm text-warning-text">
            {updateCount === 1
              ? "Necesitamos una versión actualizada de 1 documento."
              : `Necesitamos una versión actualizada de ${updateCount} documentos.`}{" "}
            La que ya nos diste se conserva.
          </p>
          <Button
            variant="secondary"
            size="sm"
            className="mt-3"
            onClick={onUploadLater}
          >
            <Upload className="h-4 w-4" aria-hidden /> Subir la versión
            actualizada
          </Button>
        </div>
      ) : null}
      {laterCount > 0 ? (
        <div className="mt-4 rounded-xl border border-gold/40 bg-gold/10 p-4">
          <p className="text-sm text-obsessed">
            {laterCount === 1
              ? "Queda 1 documento que puedes subir cuando lo tengas."
              : `Quedan ${laterCount} documentos que puedes subir cuando los tengas.`}{" "}
            Se necesitan antes de preparar tu contrato.
          </p>
          <Button
            variant="secondary"
            size="sm"
            className="mt-3"
            onClick={onUploadLater}
          >
            <Upload className="h-4 w-4" aria-hidden /> Subir documentos
            pendientes
          </Button>
        </div>
      ) : null}
      <p className="mt-3 text-sm text-muted">
        Te avisaremos por correo cuando haya algo que hacer. Si necesitas
        corregir un documento, vuelve a esta misma liga.
      </p>
      {onEditOwners ? (
        <div className="mt-4 border-t border-border pt-4">
          <p className="text-sm text-muted">
            ¿Falta o sobra un propietario, o un nombre está mal?
          </p>
          <Button
            variant="secondary"
            size="sm"
            className="mt-2"
            onClick={onEditOwners}
          >
            <Pencil className="h-4 w-4" aria-hidden />
            Corregir propietarios
          </Button>
        </div>
      ) : null}
    </Card>
  );
}
