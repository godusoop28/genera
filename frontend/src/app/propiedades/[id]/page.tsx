"use client";

import { AdvisorChip, LoadError, errorText, useApi } from "@/components/crm/CrmUi";
import { PropertyAttributesSummary, PropertyPhotos, usePropertyAttributes } from "@/components/crm/PropertyAttributes";
import { PropertyForm } from "@/components/crm/PropertyForm";
import { PropertyLeads } from "@/components/crm/PropertyLeads";
import { PropertyNotes } from "@/components/crm/PropertyNotes";
import { Features, ListingStatusBadge, SyncBadge } from "@/components/crm/PropertyUi";
import { PageContainer } from "@/components/layout/PageContainer";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { Modal } from "@/components/ui/Modal";
import { StateMessage } from "@/components/ui/StateMessage";
import { useToast } from "@/components/ui/Toast";
import { listAdvisors } from "@/lib/api/crm";
import { listPropertyExpedientes } from "@/lib/api/listing-link";
import { deleteProperty, getCaptured, retryPropertySync, updateProperty, type CapturedProperty } from "@/lib/api/properties";
import { ONLINE21_BASE_URL, formatDateTime } from "@/lib/crm/labels";
import { contractLabels, operationLabels, priceOf, subtypeLabel, typeLabels } from "@/lib/crm/property-labels";
import { useCan } from "@/lib/permissions";
import { AlertTriangle, ArrowLeft, ExternalLink, Pencil, RefreshCw, Trash2 } from "lucide-react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { use, useState, type ReactNode } from "react";

export default function CapturedPropertyPage({ params }: PageProps<"/propiedades/[id]">) {
  const { id } = use(params);
  const can = useCan();
  const seesAll = can("LEAD_VIEW_ALL");
  const detail = useApi(() => getCaptured(id), [id]);
  const advisors = useApi(() => (seesAll ? listAdvisors() : Promise.resolve([])), [seesAll]);
  // ?editar=1: viene de "Editar desde Genera" en la ficha de 21Online.
  const searchParams = useSearchParams();
  const [editing, setEditing] = useState(searchParams.get("editar") === "1");
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const router = useRouter();
  const { showToast } = useToast();

  const remove = async () => {
    setDeleting(true);
    try {
      const result = await deleteProperty(id);
      setConfirmDelete(false);
      if (!result) {
        showToast("Propiedad eliminada.");
        router.push("/propiedades?vista=capturadas");
        return;
      }
      detail.setData(result);
      showToast("Propiedad dada de baja: quedó cancelada en 21Online.");
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setDeleting(false);
    }
  };

  if (detail.error && !detail.data) {
    return (
      <PageContainer title="Propiedad">
        <LoadError message={detail.error} onRetry={detail.reload} />
      </PageContainer>
    );
  }
  if (!detail.data) {
    return (
      <PageContainer title="Propiedad">
        <StateMessage kind="loading" title="Cargando propiedad…" />
      </PageContainer>
    );
  }

  const p = detail.data;
  return (
    <PageContainer
      title={p.data.headline}
      subtitle={
        <Link href="/propiedades?vista=capturadas" className="inline-flex items-center gap-1 hover:text-obsessed">
          <ArrowLeft className="h-4 w-4" aria-hidden /> Propiedades capturadas
        </Link>
      }
      action={
        p.canEdit && !editing ? (
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" onClick={() => setEditing(true)}>
              <Pencil className="h-4 w-4" aria-hidden /> Editar
            </Button>
            {p.data.status !== "cancelada" || !p.online21Id ? (
              <Button variant="ghost" onClick={() => setConfirmDelete(true)}>
                <Trash2 className="h-4 w-4" aria-hidden /> Eliminar
              </Button>
            ) : null}
          </div>
        ) : null
      }
    >
      <Modal
        open={confirmDelete}
        onClose={() => setConfirmDelete(false)}
        title="Eliminar propiedad"
        footer={
          <>
            <Button variant="ghost" onClick={() => setConfirmDelete(false)} disabled={deleting}>
              Cancelar
            </Button>
            <Button variant="danger" onClick={remove} disabled={deleting}>
              {deleting ? "Eliminando…" : p.online21Id ? "Dar de baja en 21Online" : "Eliminar"}
            </Button>
          </>
        }
      >
        <p className="text-sm text-muted">
          {p.online21Id
            ? "Ya está en 21Online, que no permite borrar propiedades: quedará con estatus \u201ccancelada\u201d allá y aquí, y dejará de promocionarse. Puedes reactivarla después cambiando su estatus."
            : "Todavía no llegó a 21Online, así que se borra de Genera."}
        </p>
      </Modal>
      <SyncCard property={p} onChange={detail.setData} />
      <LinkedExpedientesCard propertyId={p.id} contractType={p.data.contractType} />
      {editing ? (
        <PropertyForm
          initial={p.data}
          advisors={advisors.data ?? []}
          canChooseAdvisor={seesAll}
          submitLabel={p.online21Id ? "Guardar y actualizar en 21Online" : "Guardar y publicar en 21Online"}
          onCancel={() => setEditing(false)}
          onSubmit={async (data) => {
            const saved = await updateProperty(p.id, data);
            detail.setData(saved);
            setEditing(false);
          }}
        />
      ) : (
        <Summary property={p} onChange={detail.setData} />
      )}
    </PageContainer>
  );
}

/** CC#54: expedientes vinculados con esta propiedad (solo los que el usuario puede ver). */
function LinkedExpedientesCard({ propertyId, contractType }: { propertyId: string; contractType: string | null | undefined }) {
  const can = useCan();
  const linked = useApi(() => (can("EXPEDIENT_VIEW_ALL") || can("EXPEDIENT_VIEW_OWN") ? listPropertyExpedientes(propertyId) : Promise.resolve([])), [propertyId]);
  const type = (contractType ?? "").toLowerCase();
  const captation = type.includes("exclusiv") ? "Exclusiva" : type.includes("opci") ? "En opción" : null;
  return (
    <Card className="mb-5">
      <CardHeader
        title="Expediente vinculado"
        description={`Tipo de captación en la publicación: ${captation ?? "pendiente de verificar (21Online no lo indica)"}.`}
      />
      {linked.error ? <p className="text-sm text-danger-text">{linked.error}</p> : null}
      {linked.data && linked.data.length === 0 ? (
        <p className="rounded-lg border border-dashed border-warning-text/40 bg-warning-bg px-3 py-2 text-sm text-warning-text">
          Pendiente de vinculación: ningún expediente que puedas ver está ligado a esta propiedad. Se vincula desde el resumen del expediente.
        </p>
      ) : null}
      {linked.data && linked.data.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {linked.data.map((e) => (
            <li key={e.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border px-3 py-2 text-sm">
              <span className="min-w-0">
                <span className="font-semibold text-obsessed">{e.propertyName || "Nombre pendiente"}</span>{" "}
                <span className="font-mono text-obsessed">{e.propertyKey ?? "Clave pendiente"}</span>
                <span className="block text-xs text-muted">
                  Folio {e.folio} · Dueño: {e.ownerName || "pendiente"}
                </span>
              </span>
              <Link href={`/expedientes/${e.id}`} className="inline-flex items-center gap-1 font-medium text-dark-gold hover:underline">
                Ver expediente <ExternalLink className="h-4 w-4" aria-hidden />
              </Link>
            </li>
          ))}
        </ul>
      ) : null}
      {linked.data && linked.data.length > 1 ? (
        <p className="mt-2 text-xs font-medium text-warning-text">Hay más de un expediente vinculado a esta propiedad: revisa cuál corresponde.</p>
      ) : null}
    </Card>
  );
}

function SyncCard({ property: p, onChange }: { property: CapturedProperty; onChange: (p: CapturedProperty) => void }) {
  const { showToast } = useToast();
  const [busy, setBusy] = useState(false);
  const retry = async () => {
    setBusy(true);
    try {
      const updated = await retryPropertySync(p.id);
      onChange(updated);
      showToast(updated.syncStatus === "DONE" ? "Propiedad enviada a 21Online" : "21Online aún no la aceptó");
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card className="mb-5">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
        <div className="min-w-0 space-y-2">
          <div className="flex flex-wrap items-center gap-2">
            <SyncBadge status={p.syncStatus} />
            {p.online21Id ? (
              <a
                href={`${ONLINE21_BASE_URL}/propiedades/ver/${p.online21Id}`}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1 text-sm font-medium text-dark-gold hover:text-obsessed"
              >
                Número {p.online21Id} en 21Online <ExternalLink className="h-3.5 w-3.5" aria-hidden />
              </a>
            ) : null}
          </div>
          {p.syncStatus === "DONE" && p.syncedAt ? <p className="text-sm text-muted">Última sincronización: {formatDateTime(p.syncedAt)}.</p> : null}
          {p.online21Id ? (
            <p className="text-sm text-muted">
              {p.origin === "ONLINE21" ? "Dada de alta en 21Online y vinculada aquí. " : ""}
              Sincronizada en ambos sentidos: lo que se edite en 21Online se trae solo cada pocos minutos
              {p.remoteModifiedAt ? ` (último cambio allá: ${formatDateTime(p.remoteModifiedAt)})` : ""}.
            </p>
          ) : null}
          {p.syncError ? <p className="text-sm text-danger-text">{p.syncError}</p> : null}
          {p.syncUncertain ? (
            <p className="flex items-start gap-2 text-sm text-warning-text">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
              Antes de reintentar, busca la propiedad en 21Online: pudo haberse guardado aunque no hubo respuesta, y reintentar la duplicaría.
            </p>
          ) : null}
          {p.advisor && !p.advisorLinked ? (
            <p className="text-sm text-muted">
              {p.advisor.name} no tiene vinculado su usuario de 21Online (CRM → Asesores), así que 21Online la registra a nombre de la llave de la API.
            </p>
          ) : null}
        </div>
        {p.canEdit && p.syncStatus !== "DONE" ? (
          <Button variant="secondary" onClick={retry} disabled={busy} className="shrink-0">
            <RefreshCw className="h-4 w-4" aria-hidden /> {busy ? "Enviando…" : "Reintentar envío"}
          </Button>
        ) : null}
      </div>
    </Card>
  );
}

function Summary({ property: p, onChange }: { property: CapturedProperty; onChange: (p: CapturedProperty) => void }) {
  const d = p.data;
  const attributes = usePropertyAttributes();
  const address = [d.street && (d.extNumber ? `${d.street} ${d.extNumber}` : d.street), d.neighborhood, d.municipality, d.state, d.postalCode].filter(Boolean).join(", ");
  return (
    <div className="grid grid-cols-1 gap-5 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
      <Card>
        <CardHeader title={priceOf(d)} description={`${p.propertyTypeLabel ?? `${subtypeLabel(d.subtype)} · ${typeLabels[d.propertyType]}`} · ${operationLabels[d.operation]}`} action={<ListingStatusBadge status={d.status} />} />
        <Features bedrooms={d.bedrooms} bathrooms={d.bathrooms} builtM2={d.builtM2} landM2={d.landM2} />
        {d.description ? <p className="mt-4 whitespace-pre-line text-sm text-obsessed">{d.description}</p> : <p className="mt-4 text-sm text-muted">Sin descripción.</p>}
      </Card>
      <Card>
        <CardHeader title="Datos" />
        <dl className="space-y-3 text-sm">
          <Row label="Asesor">
            <AdvisorChip advisor={p.advisor} emptyLabel="Sin asesor" />
          </Row>
          <Row label="Ubicación">{address}</Row>
          <Row label="En internet">
            {d.publishOnline ? "Sí" : "No"}
            {d.hidePrice ? " · precio oculto" : ""}
            {d.hideStreet ? " · calle oculta" : d.hideNumber ? " · número oculto" : ""}
          </Row>
          {d.contractType ? <Row label="Contrato">{contractLabels[d.contractType] ?? d.contractType}</Row> : null}
          {d.commission !== null ? <Row label="Comisión">{d.commission}%</Row> : null}
          {d.halfBathrooms ? <Row label="Medios baños">{d.halfBathrooms}</Row> : null}
          {d.parking !== null ? <Row label="Estacionamientos">{d.parking}</Row> : null}
          {d.levels !== null ? <Row label="Niveles">{d.levels}</Row> : null}
          {d.age !== null ? <Row label="Antigüedad">{d.age} años</Row> : null}
          {d.maintenanceFee !== null ? <Row label="Mantenimiento">{priceOf({ operation: "venta", salePrice: d.maintenanceFee, rentPrice: null, currency: d.currency })}</Row> : null}
          <Row label={p.origin === "ONLINE21" ? (p.createdBy ? "Vinculó" : "Importada") : "Capturó"}>
            {p.createdBy ? `${p.createdBy.name} · ` : "De 21Online · "}
            {formatDateTime(p.createdAt)}
          </Row>
        </dl>
      </Card>
      <div className="space-y-5 lg:col-span-2">
        <PropertyNotes property={p} onChange={onChange} />
        {p.online21Id ? <PropertyLeads online21Id={p.online21Id} /> : null}
        <PropertyPhotos photos={p.photos ?? []} />
        {attributes.data ? <PropertyAttributesSummary catalog={attributes.data} extras={d.extras ?? {}} /> : null}
      </div>
    </div>
  );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid grid-cols-[8.5rem_minmax(0,1fr)] gap-3">
      <dt className="text-muted">{label}</dt>
      <dd className="min-w-0 text-obsessed">{children}</dd>
    </div>
  );
}
