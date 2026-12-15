"use client";

import { SimpleMarkdown } from "@/components/feasibility/SimpleMarkdown";
import { Button } from "@/components/ui/Button";
import { Modal } from "@/components/ui/Modal";
import { useToast } from "@/components/ui/Toast";
import { askConsultation, clearConsultation, getConsultation, type Consultation, type ConsultationMessage } from "@/lib/api/consultations";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { cn } from "@/lib/utils";
import { Loader2, SendHorizontal, Sparkles } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";

const isOpen = (m: ConsultationMessage) => m.status === "QUEUED" || m.status === "PENDING";

/**
 * Control de Cambios #57: un directivo elige documentos del expediente y le pregunta a la IA. Solo
 * lee: no cambia documentos, datos ni autorizaciones. La conversación solo la ve quien la hizo.
 */
export function AiConsultation({ expedienteId, initialDocumentId, onClose }: { expedienteId: string; initialDocumentId?: string; onClose: () => void }) {
  const { showToast } = useToast();
  const [data, setData] = useState<Consultation | null>(null);
  const [selected, setSelected] = useState<string[]>(initialDocumentId ? [initialDocumentId] : []);
  const [text, setText] = useState("");
  const [sending, setSending] = useState(false);
  const bottom = useRef<HTMLDivElement>(null);

  const load = useCallback(
    () =>
      getConsultation(expedienteId)
        .then(setData)
        .catch((err) => showToast(errorText(err))),
    [expedienteId, showToast],
  );
  useEffect(() => {
    load();
  }, [load]);

  const messages = data?.messages ?? [];
  const pending = messages.some(isOpen);
  useEffect(() => {
    if (!pending) return;
    const timer = window.setInterval(load, 4000);
    return () => window.clearInterval(timer);
  }, [pending, load]);
  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [messages.length, pending]);

  const max = data?.maxDocuments ?? 0;
  const ready = new Set((data?.documents ?? []).filter((d) => d.ready).map((d) => d.id));
  const chosen = selected.filter((id) => ready.has(id));
  const canSend = Boolean(data?.available) && !sending && !pending && text.trim().length > 0 && chosen.length > 0;

  const send = async () => {
    if (!canSend) return;
    setSending(true);
    try {
      setData(await askConsultation(expedienteId, text.trim(), chosen));
      setText("");
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setSending(false);
    }
  };

  return (
    <Modal open onClose={onClose} size="xl" title="Consultar con IA">
      <div className="flex h-[70vh] flex-col gap-3">
        <fieldset className="rounded-lg border border-border p-3">
          <legend className="px-1 text-sm font-medium text-obsessed">
            Documentos a consultar ({chosen.length} de máximo {max || "…"})
          </legend>
          {data && data.documents.length === 0 ? <p className="text-sm text-muted">Este expediente todavía no tiene documentos con archivo.</p> : null}
          <div className="flex max-h-32 flex-wrap gap-x-4 gap-y-1.5 overflow-y-auto">
            {(data?.documents ?? []).map((d) => {
              const checked = chosen.includes(d.id);
              return (
                <label key={d.id} className={cn("flex items-center gap-2 text-sm", d.ready ? "text-obsessed" : "text-muted")}>
                  <input
                    type="checkbox"
                    className="h-4 w-4"
                    checked={checked}
                    disabled={!d.ready || pending || (!checked && chosen.length >= max)}
                    onChange={(e) => setSelected(e.target.checked ? [...chosen, d.id] : chosen.filter((id) => id !== d.id))}
                  />
                  {d.name}
                  {d.ready ? "" : " (procesándose)"}
                </label>
              );
            })}
          </div>
        </fieldset>

        {data && !data.available ? (
          <p className="rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">La inteligencia artificial no está configurada en el servidor.</p>
        ) : null}

        <div className="flex-1 space-y-3 overflow-y-auto rounded-lg bg-app-bg p-3" aria-live="polite">
          {data === null ? (
            <p className="text-sm text-muted">Cargando…</p>
          ) : messages.length === 0 ? (
            <p className="text-sm text-muted">
              Elige los documentos y escribe tu pregunta, por ejemplo: «¿La escritura menciona alguna hipoteca vigente?». La respuesta indica en qué documento y
              página está cada dato. Solo tú ves esta conversación.
            </p>
          ) : (
            messages.map((m) => <Bubble key={m.id} message={m} />)
          )}
          <div ref={bottom} />
        </div>

        <form
          className="flex items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            send();
          }}
        >
          <textarea
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                send();
              }
            }}
            rows={2}
            maxLength={4000}
            placeholder={pending ? "La IA está respondiendo…" : chosen.length === 0 ? "Primero elige al menos un documento" : "Escribe tu pregunta"}
            aria-label="Pregunta"
            className="min-h-11 flex-1 resize-none rounded-xl border border-border bg-card px-3.5 py-2.5 text-sm text-obsessed outline-none focus:border-gold"
          />
          <Button type="submit" disabled={!canSend} aria-label="Enviar">
            {sending ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> : <SendHorizontal className="h-4 w-4" aria-hidden />}
          </Button>
        </form>
        <div className="flex flex-wrap items-start justify-between gap-2 text-xs text-muted">
          <p className="max-w-xl">
            Apoyo elaborado con IA a partir de los documentos elegidos, sin consultar leyes ni internet. Verifica lo importante en el documento; las dudas legales
            debe validarlas un profesional del derecho. No cambia ningún dato ni autorización.
          </p>
          {messages.length > 0 ? (
            <button
              type="button"
              className="text-dark-gold hover:underline"
              onClick={async () => {
                if (!window.confirm("¿Borrar esta conversación? Los documentos no se modifican.")) return;
                try {
                  await clearConsultation(expedienteId);
                  await load();
                } catch (err) {
                  showToast(errorText(err));
                }
              }}
            >
              Borrar conversación
            </button>
          ) : null}
        </div>
      </div>
    </Modal>
  );
}

function Bubble({ message: m }: { message: ConsultationMessage }) {
  const user = m.role === "USER";
  return (
    <div className={cn("flex", user ? "justify-end" : "justify-start")}>
      <div className={cn("max-w-[88%] rounded-2xl px-3.5 py-2.5", user ? "bg-brand-ink text-white" : "border border-border bg-card")}>
        {user ? (
          <p className="whitespace-pre-wrap text-sm">{m.content}</p>
        ) : isOpen(m) ? (
          <p className="flex items-center gap-2 text-sm text-muted">
            <Sparkles className="h-4 w-4 animate-pulse text-gold" aria-hidden /> Leyendo los documentos… puede tardar un par de minutos.
          </p>
        ) : m.status === "FAILED" ? (
          <p className="text-sm text-danger-text">{m.error ?? "La IA no pudo responder. Vuelve a preguntar."}</p>
        ) : (
          <SimpleMarkdown text={m.content ?? ""} />
        )}
        <p className={cn("mt-1 text-[10px]", user ? "text-white/60" : "text-muted")}>
          {m.documents.join(", ")} · {formatDateTime(m.createdAt)}
        </p>
      </div>
    </div>
  );
}
