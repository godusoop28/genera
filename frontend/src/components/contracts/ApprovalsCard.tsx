"use client";

import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { Modal } from "@/components/ui/Modal";
import { useToast } from "@/components/ui/Toast";
import { actOnApproval, getApprovals, type Approval, type ApprovalKind, type ApprovalStep, type Approvals } from "@/lib/api/approvals";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { Eye } from "lucide-react";
import { useCallback, useEffect, useState } from "react";

const kindLabel: Record<ApprovalKind, string> = { DOCUMENTS: "Documentos", CONTRACT: "Contrato" };
const statusLabel = { PENDING_REVIEW: "Pendiente de revisión", NEEDS_CORRECTIONS: "Requiere correcciones", APPROVED: "Aprobado" } as const;
const statusTone = { PENDING_REVIEW: "warning", NEEDS_CORRECTIONS: "danger", APPROVED: "success" } as const;
const stepLabel: Record<ApprovalStep["action"], string> = {
  REQUESTED: "solicitó la revisión",
  APPROVED: "dio su visto bueno",
  RETURNED: "pidió correcciones",
  INVALIDATED: "hizo un cambio y el visto bueno dejó de valer",
};

type Action = "request" | "approve" | "return";

/**
 * Control de Cambios #60: los dos vistos buenos que hacen falta para descargar el contrato o
 * enviarlo a firma. Cada uno lo da solo su responsable, desde su cuenta; el servidor lo vuelve a
 * validar. stamp: cualquier valor que cambie cuando cambien los documentos o el contrato.
 */
export function ApprovalsCard({
  expedienteId,
  only,
  stamp,
  onChanged,
  onViewContract,
}: {
  expedienteId: string;
  only?: ApprovalKind;
  stamp: string;
  onChanged?: () => void;
  onViewContract?: (contractId: string, version: number) => void;
}) {
  const { showToast } = useToast();
  const can = useCan();
  const [data, setData] = useState<Approvals | null>(null);
  const [acting, setActing] = useState<{ approval: Approval; action: Action } | null>(null);
  const [showHistory, setShowHistory] = useState(false);

  const load = useCallback(() => {
    getApprovals(expedienteId)
      .then(setData)
      .catch((err) => showToast(errorText(err)));
  }, [expedienteId, showToast]);

  useEffect(() => {
    load();
  }, [load, stamp]);

  if (!data) return null;
  const canRequest = can("CONTRACT_GENERATE") || can("CONTRACT_PREPARE") || can("DOCUMENT_UPLOAD");
  const approvals = [data.documents, data.contract].filter((a) => !only || a.kind === only);
  const history = data.history.filter((s) => !only || s.kind === only);

  return (
    <Card>
      <CardHeader
        title={only ? `Visto bueno de ${kindLabel[only].toLowerCase()}` : "Vistos buenos"}
        description="El contrato solo se descarga o se envía a firma con los dos vistos buenos vigentes: documentos y contrato. Si algo cambia después, hay que pedir la revisión otra vez."
      />
      <ul className="flex flex-col gap-3">
        {approvals.map((a) => (
          <li key={a.kind} className="rounded-lg border border-border p-3 text-sm">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="font-medium text-obsessed">
                {kindLabel[a.kind]}
                {a.contractVersion ? ` · versión ${a.contractVersion}` : ""}
                <span className="font-normal text-muted"> · {a.approverName ? `corresponde a ${a.approverName}` : "sin responsable asignado"}</span>
              </p>
              <Badge tone={statusTone[a.status]}>{statusLabel[a.status]}</Badge>
            </div>
            {a.requested ? <p className="mt-1 text-xs text-muted">Revisión solicitada; todavía no hay visto bueno.</p> : null}
            {a.last && a.last.action !== "REQUESTED" ? (
              <p className="mt-1 text-xs text-muted">
                {a.last.actorName ?? "El sistema"} {stepLabel[a.last.action]} el {formatDateTime(a.last.createdAt)}
                {a.last.note ? `: ${a.last.note}` : ""}
              </p>
            ) : null}
            {a.unavailableReason ? <p className="mt-1 text-xs text-warning-text">{a.unavailableReason}</p> : null}
            {!a.approverName ? <p className="mt-1 text-xs text-warning-text">El administrador elige a la persona responsable en Configuración.</p> : null}
            <div className="mt-2 flex flex-wrap gap-2">
              {a.kind === "CONTRACT" && a.contractId && onViewContract ? (
                <Button variant="ghost" size="sm" onClick={() => onViewContract(a.contractId!, a.contractVersion!)}>
                  <Eye className="h-4 w-4" aria-hidden /> Leer el contrato
                </Button>
              ) : null}
              {canRequest && a.approverName && !a.mine && !a.unavailableReason && !a.requested && a.status !== "APPROVED" ? (
                <Button variant="secondary" size="sm" onClick={() => setActing({ approval: a, action: "request" })}>
                  Solicitar revisión
                </Button>
              ) : null}
              {a.mine && !a.unavailableReason ? (
                <>
                  {a.status !== "APPROVED" ? (
                    <Button size="sm" onClick={() => setActing({ approval: a, action: "approve" })}>
                      Dar visto bueno
                    </Button>
                  ) : null}
                  <Button variant="secondary" size="sm" onClick={() => setActing({ approval: a, action: "return" })}>
                    Regresar con observaciones
                  </Button>
                </>
              ) : null}
            </div>
          </li>
        ))}
      </ul>

      {history.length > 0 ? (
        <div className="mt-3">
          <button type="button" className="text-sm text-dark-gold hover:underline" onClick={() => setShowHistory((v) => !v)}>
            {showHistory ? "Ocultar" : "Ver"} historial ({history.length})
          </button>
          {showHistory ? (
            <ul className="mt-2 flex max-h-72 flex-col gap-2 overflow-y-auto text-xs">
              {history.map((s) => (
                <li key={s.id} className="rounded-lg bg-app-bg px-3 py-2">
                  <p className="text-obsessed">
                    {kindLabel[s.kind]}
                    {s.contractVersion ? ` versión ${s.contractVersion}` : ""} · {s.actorName ?? "El sistema"}{" "}
                    {stepLabel[s.action]} · {formatDateTime(s.createdAt)}
                  </p>
                  {s.note ? <p className="text-muted">{s.note}</p> : null}
                  {s.kind === "DOCUMENTS" && s.items.length > 0 ? (
                    <details className="text-muted">
                      <summary className="cursor-pointer">Documentos ({s.items.length})</summary>
                      <ul className="ml-4 list-disc">
                        {s.items.map((item, i) => (
                          <li key={i}>{item}</li>
                        ))}
                      </ul>
                    </details>
                  ) : null}
                </li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}

      {acting ? (
        <ActionModal
          {...acting}
          onClose={() => setActing(null)}
          onConfirm={async (note) => {
            try {
              setData(await actOnApproval(expedienteId, acting.approval, acting.action, note));
              showToast(
                acting.action === "request"
                  ? `Se avisó a ${acting.approval.approverName}. Todavía no es un visto bueno.`
                  : acting.action === "approve"
                    ? "Visto bueno registrado."
                    : "Observaciones enviadas.",
              );
              onChanged?.();
            } catch (err) {
              showToast(errorText(err));
              load(); // Lo más común: cambió mientras se revisaba.
            }
            setActing(null);
          }}
        />
      ) : null}
    </Card>
  );
}

function ActionModal({
  approval: a,
  action,
  onClose,
  onConfirm,
}: {
  approval: Approval;
  action: Action;
  onClose: () => void;
  onConfirm: (note: string) => Promise<void>;
}) {
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const what = a.kind === "DOCUMENTS" ? "los documentos del expediente" : `el contrato versión ${a.contractVersion}`;
  const title = action === "request" ? "Solicitar revisión" : action === "approve" ? "Dar visto bueno" : "Regresar con observaciones";
  return (
    <Modal
      open
      onClose={onClose}
      title={title}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            disabled={busy || (action === "return" && note.trim().length < 10)}
            onClick={async () => {
              setBusy(true);
              await onConfirm(note);
            }}
          >
            {busy ? "Guardando…" : action === "approve" ? "Confirmo mi visto bueno" : title}
          </Button>
        </>
      }
    >
      <p className="text-sm text-muted">
        {action === "request"
          ? `${a.approverName} recibirá un aviso para revisar ${what}.`
          : action === "approve"
            ? `Confirmas que revisaste ${what}. Queda registrado con tu nombre, fecha y hora, y vale solo para lo que se muestra aquí.`
            : `Explica qué hay que corregir en ${what}. Se avisa al asesor y a quien pidió la revisión.`}
      </p>
      {a.kind === "DOCUMENTS" && action !== "request" ? (
        <ul className="ml-5 mt-2 max-h-52 list-disc overflow-y-auto text-sm text-obsessed">
          {a.items.map((item, i) => (
            <li key={i}>{item}</li>
          ))}
        </ul>
      ) : null}
      <label className="mt-3 block text-sm font-medium text-obsessed">
        {action === "return" ? "Observaciones" : "Nota (opcional)"}
        <textarea
          value={note}
          onChange={(e) => setNote(e.target.value)}
          rows={3}
          maxLength={1000}
          className="mt-1 w-full rounded-xl border border-border bg-card px-3.5 py-2.5 text-sm font-normal outline-none focus:border-gold"
        />
      </label>
    </Modal>
  );
}
