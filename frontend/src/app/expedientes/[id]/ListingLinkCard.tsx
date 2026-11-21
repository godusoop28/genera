"use client";

import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { Input } from "@/components/ui/Input";
import { Modal } from "@/components/ui/Modal";
import { useToast } from "@/components/ui/Toast";
import { ApiError } from "@/lib/api/client";
import {
  captationLabels,
  getListingLink,
  listListingCandidates,
  removeListingLink,
  saveListingLink,
  verifyListingCaptation,
  type CaptationType,
  type ListingLinkView,
  type ListingPropertyCard,
} from "@/lib/api/listing-link";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { CircleAlert, ExternalLink, Link2, Loader2, Search, Unlink } from "lucide-react";
import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import type { ExpedienteContext } from "./page";

/**
 * CC#54: vínculo del expediente con su propiedad del CRM y su publicación de Century 21
 * (21Online). Muestra si la publicación está en exclusiva o en opción; si no se puede comprobar,
 * lo dice como pendiente, sin suponerlo.
 */
export function ListingLinkCard({ expediente }: Pick<ExpedienteContext, "expediente">) {
  const can = useCan();
  const { showToast } = useToast();
  const [view, setView] = useState<ListingLinkView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [choosing, setChoosing] = useState(false);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    getListingLink(expediente.id)
      .then((v) => {
        setView(v);
        setError(null);
      })
      .catch((err) => setError(errorText(err)));
  }, [expediente.id]);

  useEffect(() => {
    if (can("PROPERTY_VIEW")) load();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- can() depende de la sesión
  }, [load]);

  if (!can("PROPERTY_VIEW")) return null;

  const verify = async (type: CaptationType | null) => {
    setBusy(true);
    try {
      setView(await verifyListingCaptation(expediente.id, type));
      showToast(type ? `Se registró la verificación: ${captationLabels[type]}.` : "Se quitó la verificación manual.");
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
    }
  };

  const unlink = async () => {
    setBusy(true);
    try {
      await removeListingLink(expediente.id);
      showToast("Se quitó el vínculo. El expediente queda pendiente de vincular.");
      load();
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
    }
  };

  const p = view?.property;
  return (
    <Card>
      <CardHeader
        title="Propiedad del CRM y publicación en Century 21"
        description="Vincula este expediente con su propiedad en Propiedades del CRM y su publicación en 21Online para consultar si está en exclusiva o en opción."
      />
      {error ? <p className="text-sm text-danger-text">{error}</p> : null}
      {!view && !error ? (
        <p className="flex items-center gap-2 text-sm text-muted">
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> Cargando…
        </p>
      ) : null}
      {view && !view.linked ? (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-dashed border-warning-text/40 bg-warning-bg px-4 py-3">
          <p className="text-sm font-medium text-warning-text">Pendiente de vinculación: aún no se relaciona con una propiedad ni con su publicación.</p>
          {view.canEdit ? (
            <Button size="sm" onClick={() => setChoosing(true)}>
              <Link2 className="h-4 w-4" aria-hidden /> Vincular propiedad
            </Button>
          ) : null}
        </div>
      ) : null}
      {view && view.linked && p ? (
        <div className="flex flex-col gap-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="min-w-0 rounded-xl bg-app-bg p-3">
              <p className="text-[11px] font-semibold uppercase tracking-wider text-muted">Este expediente</p>
              <p className="mt-1 break-words font-semibold text-obsessed">{view.propertyName || <span className="italic text-muted">Nombre pendiente</span>}</p>
              <p className="font-mono text-sm text-obsessed">{view.propertyKey ?? <span className="font-sans italic text-muted">Clave pendiente</span>}</p>
              <p className="text-xs text-muted">Folio {view.expedienteFolio}</p>
            </div>
            <div className="min-w-0 rounded-xl bg-app-bg p-3">
              <p className="text-[11px] font-semibold uppercase tracking-wider text-muted">Propiedad vinculada</p>
              <Link href={`/propiedades/${p.id}`} className="mt-1 block break-words font-semibold text-dark-gold hover:underline">
                {p.headline}
              </Link>
              <p className="text-sm text-muted">{[p.propertyTypeLabel, p.location].filter(Boolean).join(" · ")}</p>
              <p className="text-xs text-muted">
                {p.online21Id ? `ID 21Online ${p.online21Id}` : "Aún sin ID de 21Online"}
                {p.advisorName ? ` · Asesor: ${p.advisorName}` : ""}
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 text-sm">
            <span className="font-medium text-obsessed">Tipo de captación:</span>
            {view.captationType ? (
              <Badge tone={view.captationType === "EXCLUSIVA" ? "success" : "info"}>{captationLabels[view.captationType]}</Badge>
            ) : (
              <Badge tone="warning">Pendiente de verificar</Badge>
            )}
            <span className="text-xs text-muted">
              {view.captationStatus === "PUBLICATION"
                ? "Según la publicación en 21Online."
                : view.captationStatus === "VERIFIED"
                  ? `Verificado a mano por ${view.verifiedByName ?? "—"} el ${formatDateTime(view.verifiedAt)}.`
                  : "La publicación no lo indica o no se ha comprobado."}
            </span>
          </div>

          <div className="flex flex-wrap gap-2 text-sm">
            {p.online21Id ? (
              <Link
                href={`/propiedades/21online/${p.online21Id}`}
                className="inline-flex items-center gap-1.5 rounded-lg border border-border px-3 py-1.5 font-medium text-dark-gold hover:border-gold"
              >
                <ExternalLink className="h-4 w-4" aria-hidden /> Ver publicación en 21Online
              </Link>
            ) : null}
            {view.publicationUrl ? (
              <a
                href={view.publicationUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1.5 rounded-lg border border-border px-3 py-1.5 font-medium text-dark-gold hover:border-gold"
              >
                <ExternalLink className="h-4 w-4" aria-hidden /> Abrir liga de la publicación
              </a>
            ) : null}
          </div>

          {view.differences.length > 0 ? (
            <div className="rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">
              <p className="flex items-center gap-1.5 font-medium">
                <CircleAlert className="h-4 w-4" aria-hidden /> Revisar
              </p>
              <ul className="ml-5 mt-1 list-disc text-xs">
                {view.differences.map((d) => (
                  <li key={d}>{d}</li>
                ))}
              </ul>
            </div>
          ) : null}

          <p className="text-xs text-muted">
            Vinculado por {view.linkedByName ?? "—"} el {formatDateTime(view.linkedAt)}. Un borrador de contrato no se considera, por sí solo, un contrato firmado.
          </p>

          {view.canEdit ? (
            <div className="flex flex-wrap items-center gap-2 border-t border-border pt-3">
              {view.captationStatus !== "PUBLICATION" ? (
                <>
                  <span className="text-xs text-muted">Verificación manual:</span>
                  <Button size="sm" variant="secondary" disabled={busy} onClick={() => verify("EXCLUSIVA")}>
                    Es exclusiva
                  </Button>
                  <Button size="sm" variant="secondary" disabled={busy} onClick={() => verify("OPCION")}>
                    Está en opción
                  </Button>
                  {view.verifiedCaptationType ? (
                    <Button size="sm" variant="ghost" disabled={busy} onClick={() => verify(null)}>
                      Quitar verificación
                    </Button>
                  ) : null}
                </>
              ) : null}
              <Button size="sm" variant="secondary" disabled={busy} onClick={() => setChoosing(true)}>
                <Link2 className="h-4 w-4" aria-hidden /> Cambiar vínculo
              </Button>
              <Button size="sm" variant="ghost" disabled={busy} onClick={unlink}>
                <Unlink className="h-4 w-4" aria-hidden /> Quitar vínculo
              </Button>
            </div>
          ) : null}
        </div>
      ) : null}

      {choosing && view ? (
        <ChooseListingModal
          expedienteId={expediente.id}
          initialUrl={view.publicationUrl ?? ""}
          onClose={() => setChoosing(false)}
          onSaved={(v) => {
            setView(v);
            setChoosing(false);
            showToast("Vínculo guardado.");
          }}
        />
      ) : null}
    </Card>
  );
}

function ChooseListingModal({
  expedienteId,
  initialUrl,
  onClose,
  onSaved,
}: {
  expedienteId: string;
  initialUrl: string;
  onClose: () => void;
  onSaved: (v: ListingLinkView) => void;
}) {
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<ListingPropertyCard[] | null>(null);
  const [selected, setSelected] = useState<ListingPropertyCard | null>(null);
  const [url, setUrl] = useState(initialUrl);
  const [duplicate, setDuplicate] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    let active = true;
    const t = window.setTimeout(() => {
      listListingCandidates(expedienteId, query)
        .then((r) => active && setResults(r))
        .catch((err) => active && setError(errorText(err)));
    }, 300);
    return () => {
      active = false;
      window.clearTimeout(t);
    };
  }, [expedienteId, query]);

  const save = async (confirmDuplicate: boolean) => {
    if (!selected) return;
    setSaving(true);
    setError(null);
    try {
      onSaved(await saveListingLink(expedienteId, selected.id, url.trim() || null, confirmDuplicate));
    } catch (err) {
      if (err instanceof ApiError && err.code === "LISTING_ALREADY_LINKED") setDuplicate(err.message);
      else setError(errorText(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      open
      onClose={onClose}
      title="Vincular con la propiedad del CRM"
      size="lg"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          {duplicate ? (
            <Button disabled={saving || !selected} onClick={() => save(true)}>
              Confirmar y guardar de todos modos
            </Button>
          ) : (
            <Button disabled={saving || !selected} onClick={() => save(false)}>
              Guardar vínculo
            </Button>
          )}
        </>
      }
    >
      <div className="relative mb-3">
        <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted" aria-hidden />
        <input
          value={query}
          onChange={(e) => {
            setQuery(e.target.value);
            setDuplicate(null);
          }}
          placeholder="Buscar por título, colonia, municipio o ID de 21Online"
          aria-label="Buscar propiedad del CRM"
          className="w-full rounded-xl border border-border bg-card py-2.5 pl-9 pr-3 text-sm outline-none focus:border-gold"
        />
      </div>
      {results === null ? (
        <p className="text-sm text-muted">Buscando…</p>
      ) : results.length === 0 ? (
        <p className="text-sm text-muted">No hay propiedades que coincidan.</p>
      ) : (
        <ul className="flex max-h-80 flex-col gap-2 overflow-y-auto">
          {results.map((r) => {
            const active = selected?.id === r.id;
            return (
              <li key={r.id}>
                <button
                  type="button"
                  onClick={() => {
                    setSelected(r);
                    setDuplicate(null);
                  }}
                  aria-pressed={active}
                  className={`w-full rounded-xl border p-3 text-left transition-colors ${active ? "border-gold bg-gold/10" : "border-border hover:border-gold/60"}`}
                >
                  <p className="break-words font-medium text-obsessed">{r.headline}</p>
                  <p className="text-xs text-muted">
                    {[r.propertyTypeLabel, r.location].filter(Boolean).join(" · ")}
                    {r.online21Id ? ` · ID 21Online ${r.online21Id}` : " · Sin ID de 21Online"}
                    {r.advisorName ? ` · ${r.advisorName}` : ""}
                  </p>
                  <p className="mt-1 text-xs">
                    Captación en la publicación:{" "}
                    <span className="font-medium text-obsessed">
                      {r.publicationCaptationType ? captationLabels[r.publicationCaptationType] : "no lo indica"}
                    </span>
                  </p>
                  {r.linkedExpedientes.length > 0 ? (
                    <p className="mt-1 text-xs font-medium text-warning-text">
                      Ya vinculada a: {r.linkedExpedientes.map((e) => `${e.folio}${e.propertyKey ? ` (${e.propertyKey})` : ""}`).join(", ")}
                    </p>
                  ) : null}
                </button>
              </li>
            );
          })}
        </ul>
      )}
      <Input
        label="Liga de la publicación (opcional)"
        value={url}
        onChange={(e) => setUrl(e.target.value)}
        placeholder="https://…"
        hint="Si tienes la liga pública del anuncio de Century 21, pégala para abrirla desde el expediente."
        containerClassName="mt-4"
        maxLength={500}
      />
      {duplicate ? <p className="mt-3 rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">{duplicate}</p> : null}
      {error ? <p className="mt-3 text-sm text-danger-text">{error}</p> : null}
    </Modal>
  );
}
