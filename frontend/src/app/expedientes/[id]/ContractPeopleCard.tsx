"use client";

import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { useToast } from "@/components/ui/Toast";
import { updateParticipant } from "@/lib/api/expedientes";
import { getExpedienteExtractedFields } from "@/lib/api/extraction";
import type { ParticipantRequest, ParticipantResponse } from "@/lib/api/types";
import { buildDetectedData, type DetectedData } from "@/lib/detected-data";
import { errorText } from "@/lib/errors";
import { civilStatusLabels, companyOwnerLabel, formatDate, idDocumentLabels, label, participantRoleLabels } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { cn } from "@/lib/utils";
import { Pencil, UserRound } from "lucide-react";
import { useEffect, useState } from "react";
import type { ExpedienteContext } from "./page";
import { ParticipantModal, toRequest } from "./ParticipantsTab";

/** Ancla de cada persona: el aviso de faltantes enlaza aquí. */
export const participantAnchor = (id: string) => `contrato-persona-${id}`;

interface Row {
  label: string;
  value: string | null;
  /** El contrato lo pide para esta persona (si falta, se marca). */
  required: boolean;
}

function rowsFor(p: ParticipantResponse, isCompany: boolean): Row[] {
  const owner = p.role === "OWNER" || p.role === "CO_OWNER";
  if (isCompany) {
    return [
      { label: "RFC", value: p.rfc, required: true },
      { label: "Correo electrónico", value: p.email, required: false },
      { label: "Teléfono", value: p.phone, required: false },
      { label: "Domicilio", value: p.address, required: true },
    ];
  }
  return [
    { label: "Nacionalidad", value: p.nationality, required: true },
    ...(owner ? [{ label: "Estado civil", value: p.civilStatus ? label(civilStatusLabels, p.civilStatus) : null, required: true }] : []),
    { label: "Fecha de nacimiento", value: p.birthDate ? formatDate(p.birthDate) : null, required: true },
    { label: "Tipo de identificación", value: p.idDocumentType ? label(idDocumentLabels, p.idDocumentType) : null, required: true },
    { label: "Folio de identificación", value: p.idDocumentNumber, required: true },
    { label: "Autoridad emisora", value: p.idDocumentIssuer, required: true },
    { label: "Correo electrónico", value: p.email, required: false },
    { label: "Teléfono", value: p.phone, required: false },
    { label: "Domicilio", value: p.address, required: owner },
  ];
}

/**
 * CC#52: los datos que el contrato pide de cada persona, en la misma pantalla de datos del
 * contrato. Lo ya capturado o extraído aparece prellenado; lo que falta se marca y se puede
 * completar o corregir aquí (queda en la bitácora con responsable, fecha y motivo).
 */
export function ContractPeopleCard({
  expediente,
  participants,
  missingByPerson,
  onSaved,
}: Pick<ExpedienteContext, "expediente" | "participants"> & {
  /** Faltantes que reporta la validación del contrato, por id de persona. */
  missingByPerson: Record<string, string[]>;
  onSaved: () => Promise<void>;
}) {
  const { showToast } = useToast();
  const can = useCan();
  // Por ahora edita quien puede corregir el expediente (EXPEDIENT_EDIT); por confirmar con C21 Genera.
  const editable = expediente.correctable && can("EXPEDIENT_EDIT");
  const [editing, setEditing] = useState<{ id: string; value: ParticipantRequest } | null>(null);
  const [detected, setDetected] = useState<DetectedData | null>(null);
  const moral = expediente.personType === "MORAL";
  const ownerId = participants.find((p) => p.role === "OWNER")?.id ?? null;

  useEffect(() => {
    getExpedienteExtractedFields(expediente.id)
      .then((obs) => setDetected(buildDetectedData(obs, ownerId)))
      .catch(() => undefined);
  }, [expediente.id, ownerId]);

  const ordered = [...participants].sort((a, b) => a.ordinal - b.ordinal);

  return (
    <Card>
      <CardHeader
        title="Datos de cada persona para el contrato"
        description="Revisa lo que se tomó de los documentos y completa o corrige lo que falte. Cada persona tiene sus propios datos; no se mezclan entre participantes."
      />
      <ul className="flex flex-col gap-4">
        {ordered.map((p) => {
          const isCompany = moral && p.role === "OWNER";
          const rows = rowsFor(p, isCompany);
          const missingRows = rows.filter((r) => r.required && !r.value);
          const reported = missingByPerson[p.id] ?? [];
          const incomplete = missingRows.length > 0 || reported.length > 0;
          return (
            <li
              key={p.id}
              id={participantAnchor(p.id)}
              className={cn("scroll-mt-24 rounded-xl border p-4", incomplete ? "border-warning-text/40" : "border-border")}
            >
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="flex min-w-0 items-center gap-3">
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-gold/25 text-dark-gold" aria-hidden>
                    <UserRound className="h-5 w-5" />
                  </span>
                  <div className="min-w-0">
                    <p className="break-words text-base font-semibold text-obsessed">{p.fullName}</p>
                    <p className="text-xs text-muted">{isCompany ? companyOwnerLabel : participantRoleLabels[p.role]}</p>
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  {incomplete ? <Badge tone="warning">Faltan datos</Badge> : <Badge tone="success">Datos completos</Badge>}
                  {editable ? (
                    <Button variant="secondary" size="sm" onClick={() => setEditing({ id: p.id, value: toRequest(p) })}>
                      <Pencil className="h-4 w-4" aria-hidden /> {incomplete ? "Completar o corregir" : "Corregir"}
                    </Button>
                  ) : null}
                </div>
              </div>
              <dl className="mt-3 grid gap-x-4 gap-y-2 text-sm sm:grid-cols-2 lg:grid-cols-3">
                {rows.map((r) => (
                  <div key={r.label} className="min-w-0">
                    <dt className="text-xs text-muted">{r.label}</dt>
                    <dd className={cn("break-words", r.value ? "text-obsessed" : r.required ? "font-medium text-warning-text" : "text-muted")}>
                      {r.value ?? (r.required ? "Falta" : "Sin capturar")}
                    </dd>
                  </div>
                ))}
              </dl>
              {reported.length > 0 ? (
                <div className="mt-3 rounded-lg bg-warning-bg px-3 py-2 text-xs text-warning-text">
                  <p className="font-medium">La validación del contrato reporta para esta persona:</p>
                  <ul className="ml-4 mt-1 list-disc">
                    {reported.map((m) => (
                      <li key={m}>{m}</li>
                    ))}
                  </ul>
                </div>
              ) : null}
            </li>
          );
        })}
      </ul>
      <p className="mt-3 text-xs text-muted">
        Guardar estos datos no marca como aceptado ni firmado el aviso de privacidad; ese estado se revisa por separado.
      </p>

      {editing ? (
        <ParticipantModal
          title={`Datos para el contrato — ${participants.find((p) => p.id === editing.id)?.fullName ?? ""}`}
          value={editing.value}
          personType={expediente.personType}
          detected={detected?.participants[editing.id]}
          onChange={(value) => setEditing({ ...editing, value })}
          onCancel={() => setEditing(null)}
          onSave={async (reason) => {
            try {
              await updateParticipant(expediente.id, editing.id, editing.value, reason || "Datos completados para el contrato");
              showToast("Datos guardados. La validación del contrato se actualizó.");
              setEditing(null);
              await onSaved();
            } catch (err) {
              showToast(errorText(err));
            }
          }}
        />
      ) : null}
    </Card>
  );
}
