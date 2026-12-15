"use client";

import { Card, CardHeader } from "@/components/ui/Card";
import { Select } from "@/components/ui/Select";
import { useToast } from "@/components/ui/Toast";
import { assignContractApprover, getContractApprovers, type ApprovalKind, type ContractApprovers } from "@/lib/api/approvals";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { useEffect, useState } from "react";

const kinds: Array<{ kind: ApprovalKind; label: string; hint: string }> = [
  { kind: "DOCUMENTS", label: "Visto bueno de documentos", hint: "La cuenta de Carmen" },
  { kind: "CONTRACT", label: "Visto bueno del contrato", hint: "La cuenta de Jorge Jurado" },
];

/** Control de Cambios #60: qué cuenta da cada visto bueno. Sin las dos, ningún contrato se descarga ni sale a firma. */
export function ContractApproversCard() {
  const can = useCan();
  const { showToast } = useToast();
  const [data, setData] = useState<ContractApprovers | null>(null);
  const allowed = can("CONTRACT_APPROVER_ASSIGN");

  useEffect(() => {
    if (allowed)
      getContractApprovers()
        .then(setData)
        .catch(() => undefined);
  }, [allowed]);

  if (!allowed || !data) return null;

  const assign = async (kind: ApprovalKind, userId: string) => {
    const person = data.candidates.find((c) => c.id === userId);
    if (!person || !window.confirm(`¿${person.name} (${person.email}) será la única persona que puede dar este visto bueno?`)) return;
    try {
      setData(await assignContractApprover(kind, userId));
      showToast("Responsable asignado.");
    } catch (err) {
      showToast(errorText(err));
    }
  };

  return (
    <Card>
      <CardHeader
        title="Vistos buenos del contrato"
        description="Solo estas cuentas pueden aprobar. Mientras falte una, el contrato para firma no se puede descargar ni enviar; los borradores sí."
      />
      <div className="flex flex-col gap-4">
        {kinds.map(({ kind, label, hint }) => {
          const current = data.approvers.find((a) => a.kind === kind);
          const missing = current && !data.candidates.some((c) => c.id === current.userId);
          return (
            <div key={kind}>
              <label className="mb-1 block text-sm font-medium text-obsessed" htmlFor={`approver-${kind}`}>
                {label}
              </label>
              <Select
                id={`approver-${kind}`}
                value={current?.userId ?? ""}
                onChange={(e) => assign(kind, e.target.value)}
                options={[
                  ...(current ? [] : [{ value: "", label: "Sin asignar" }]),
                  ...(missing ? [{ value: current.userId, label: `${current.userName} (cuenta inactiva)` }] : []),
                  ...data.candidates.map((c) => ({ value: c.id, label: `${c.name} — ${c.email}` })),
                ]}
              />
              <p className="mt-1 text-xs text-muted">
                {current ? `Asignó ${current.assignedByName ?? "el sistema"}, ${formatDateTime(current.assignedAt)}` : hint}
              </p>
            </div>
          );
        })}
      </div>
    </Card>
  );
}
