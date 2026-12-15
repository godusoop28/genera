"use client";

import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { useToast } from "@/components/ui/Toast";
import { decidePrintRequest, listPrintRequests, type PrintRequestResponse } from "@/lib/api/documents";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { useCallback, useEffect, useState } from "react";

const statusLabel = { PENDING: "Pendiente", AUTHORIZED: "Autorizada", DECLINED: "No autorizada" } as const;
const statusTone = { PENDING: "warning", AUTHORIZED: "success", DECLINED: "neutral" } as const;

/** Control de Cambios #55: solicitudes para que el administrador imprima un documento directamente. */
export function PrintRequestsCard({ expedienteId, onOpen }: { expedienteId: string; onOpen: (versionId: string, title: string) => void }) {
  const { showToast } = useToast();
  const can = useCan();
  const [requests, setRequests] = useState<PrintRequestResponse[]>([]);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    listPrintRequests(expedienteId)
      .then(setRequests)
      .catch(() => undefined); // Complementario: no interrumpe la pantalla de documentos.
  }, [expedienteId]);

  useEffect(() => {
    load();
  }, [load]);

  if (requests.length === 0) return null;

  const decide = async (id: string, authorized: boolean) => {
    setBusy(true);
    try {
      await decidePrintRequest(id, authorized);
      showToast(authorized ? "Autorizada: la impresión la hace el administrador; el asesor no recibe la descarga." : "Solicitud rechazada.");
    } catch (err) {
      showToast(errorText(err));
    } finally {
      setBusy(false);
      load();
    }
  };

  return (
    <details className="mb-4 rounded-lg border border-border px-3 py-2 text-sm" open={requests.some((r) => r.status === "PENDING")}>
      <summary className="cursor-pointer font-medium text-obsessed">Solicitudes de impresión ({requests.length})</summary>
      <ul className="mt-2 flex flex-col gap-2">
        {requests.map((r) => (
          <li key={r.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-app-bg px-3 py-2">
            <div className="min-w-0">
              <p className="text-obsessed">
                {r.documentName} <Badge tone={statusTone[r.status]}>{statusLabel[r.status]}</Badge>
              </p>
              <p className="text-xs text-muted">
                {r.requestedByName} · {formatDateTime(r.requestedAt)}
                {r.note ? ` · ${r.note}` : ""}
                {r.decidedByName ? ` · Respondió ${r.decidedByName}, ${formatDateTime(r.decidedAt)}` : ""}
              </p>
            </div>
            <div className="flex gap-2">
              {r.status === "PENDING" && can("DOCUMENT_PRINT_AUTHORIZE") ? (
                <>
                  <Button size="sm" disabled={busy} onClick={() => decide(r.id, true)}>
                    Autorizar
                  </Button>
                  <Button size="sm" variant="ghost" disabled={busy} onClick={() => decide(r.id, false)}>
                    No autorizar
                  </Button>
                </>
              ) : null}
              {r.status === "AUTHORIZED" && can("DOCUMENT_DOWNLOAD") ? (
                <Button size="sm" variant="secondary" onClick={() => onOpen(r.documentVersionId, r.documentName)}>
                  Abrir para imprimir
                </Button>
              ) : null}
            </div>
          </li>
        ))}
      </ul>
    </details>
  );
}
