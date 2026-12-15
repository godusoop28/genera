"use client";

import { Badge } from "@/components/ui/Badge";
import { Button } from "@/components/ui/Button";
import { Card, CardHeader } from "@/components/ui/Card";
import { Input } from "@/components/ui/Input";
import { Modal } from "@/components/ui/Modal";
import { Select } from "@/components/ui/Select";
import { useToast } from "@/components/ui/Toast";
import { getBackups, saveBackup, startBackup, updateBackupSettings, type BackupRun, type Backups } from "@/lib/api/backups";
import { errorText } from "@/lib/errors";
import { formatDateTime } from "@/lib/labels";
import { useCan } from "@/lib/permissions";
import { DatabaseBackup, Loader2, Save } from "lucide-react";
import { useCallback, useEffect, useState } from "react";

const statusLabel: Record<BackupRun["status"], string> = {
  RUNNING: "Generando…",
  READY: "Falta guardarlo",
  SAVED: "Guardado",
  FAILED: "Falló",
  EXPIRED: "No se guardó",
};
const statusTone = { RUNNING: "warning", READY: "warning", SAVED: "success", FAILED: "danger", EXPIRED: "danger" } as const;

function size(bytes?: number | null) {
  if (!bytes) return "";
  const mb = bytes / 1024 / 1024;
  return mb >= 1024 ? `${(mb / 1024).toFixed(1)} GB` : `${mb.toFixed(1)} MB`;
}

/** Control de Cambios #58: respaldo completo, guardado donde elija el administrador, y su recordatorio. */
export function BackupCard() {
  const can = useCan();
  const { showToast } = useToast();
  const [data, setData] = useState<Backups | null>(null);
  const [asking, setAsking] = useState(false);
  const [saving, setSaving] = useState(false);
  const allowed = can("BACKUP_MANAGE");

  const load = useCallback(
    () =>
      getBackups()
        .then(setData)
        .catch(() => undefined),
    [],
  );
  useEffect(() => {
    if (allowed) load();
  }, [allowed, load]);

  const running = data?.runs.some((r) => r.status === "RUNNING") ?? false;
  useEffect(() => {
    if (!running) return;
    const timer = window.setInterval(load, 4000);
    return () => window.clearInterval(timer);
  }, [running, load]);

  if (!allowed || !data) return null;
  const available = data.runs.find((r) => r.fileAvailable);

  const save = async (run: BackupRun) => {
    setSaving(true);
    try {
      const result = await saveBackup(run);
      if (result === "saved") showToast("Respaldo guardado completo.");
      if (result === "browser") showToast("La descarga empezó. Aquí aparecerá «Guardado» cuando termine de entregarse.");
    } catch (err) {
      showToast(`No se guardó el respaldo: ${errorText(err)}`);
    } finally {
      setSaving(false);
      load();
      window.setTimeout(load, 5000);
    }
  };

  const change = async (frequency: Backups["frequency"], responsible: string | null) => {
    try {
      setData(await updateBackupSettings(frequency, responsible));
      showToast("Recordatorio actualizado.");
    } catch (err) {
      showToast(errorText(err));
    }
  };

  return (
    <Card>
      <CardHeader
        title="Respaldo completo"
        description="Incluye datos, expedientes, documentos con todas sus versiones y configuración, en un archivo protegido con la contraseña que tú elijas."
      />
      <p className="mb-3 text-sm text-obsessed">
        Último respaldo guardado: <strong>{data.lastSuccessfulAt ? formatDateTime(data.lastSuccessfulAt) : "ninguno todavía"}</strong>
      </p>
      <div className="flex flex-wrap gap-2">
        <Button size="sm" variant={available && available.status !== "SAVED" ? "secondary" : "primary"} disabled={running} onClick={() => setAsking(true)}>
          {running ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> : <DatabaseBackup className="h-4 w-4" aria-hidden />}
          {running ? "Generando respaldo…" : "Generar respaldo completo"}
        </Button>
        {available ? (
          <Button size="sm" variant={available.status === "SAVED" ? "ghost" : "primary"} disabled={saving} onClick={() => save(available)}>
            {saving ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> : <Save className="h-4 w-4" aria-hidden />}{" "}
            {available.status === "SAVED" ? "Guardar otra copia" : "Guardar respaldo"} ({size(available.sizeBytes)})
          </Button>
        ) : null}
      </div>
      {running ? <p className="mt-2 text-xs text-muted">Puedes seguir trabajando; te avisaremos en la campana cuando esté listo para guardarse.</p> : null}
      {available && available.status !== "SAVED" ? <p className="mt-2 text-xs text-muted">Se borra del servidor 24 horas después de generarse. Si no lo guardas, no cuenta como respaldo.</p> : null}

      <div className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-2">
        <Select
          label="Recordatorio"
          value={data.frequency}
          onChange={(e) => change(e.target.value as Backups["frequency"], data.responsibleUserId ?? null)}
          options={[
            { value: "MONTHLY", label: "Cada mes" },
            { value: "WEEKLY", label: "Cada semana" },
          ]}
        />
        <Select
          label="Persona responsable"
          value={data.responsibleUserId ?? ""}
          onChange={(e) => change(data.frequency, e.target.value || null)}
          options={[{ value: "", label: "Todos los administradores" }, ...data.candidates.map((c) => ({ value: c.id, label: c.name }))]}
        />
      </div>

      {data.runs.length > 0 ? (
        <details className="mt-4 text-sm">
          <summary className="cursor-pointer font-medium text-obsessed">Respaldos e historial</summary>
          <ul className="mt-2 flex flex-col gap-2">
            {data.runs.map((r) => (
              <li key={r.id} className="rounded-lg border border-border px-3 py-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-obsessed">
                    {formatDateTime(r.requestedAt)} · {r.requestedByName}
                  </span>
                  <Badge tone={statusTone[r.status]}>{statusLabel[r.status]}</Badge>
                </div>
                <p className="text-xs text-muted">
                  {r.error ??
                    (r.completedAt ? `${size(r.sizeBytes)} · ${r.tableCount} tablas · ${r.rowCount?.toLocaleString("es-MX")} registros · ${r.fileCount} archivos` : "")}
                  {r.missingCount ? ` · ${r.missingCount} archivo(s) ya no estaban en el almacenamiento` : ""}
                </p>
              </li>
            ))}
          </ul>
          <ul className="mt-3 max-h-48 overflow-y-auto text-xs text-muted">
            {data.history.map((h, i) => (
              <li key={i}>
                {formatDateTime(h.createdAt)} · {h.actorName}: {h.detail}
              </li>
            ))}
          </ul>
        </details>
      ) : null}

      {asking ? (
        <PasswordModal
          min={data.minPasswordLength}
          onClose={() => setAsking(false)}
          onConfirm={async (password) => {
            try {
              await startBackup(password);
              setAsking(false);
            } catch (err) {
              showToast(errorText(err));
            }
            load();
          }}
        />
      ) : null}
    </Card>
  );
}

function PasswordModal({ min, onClose, onConfirm }: { min: number; onClose: () => void; onConfirm: (password: string) => Promise<void> }) {
  const [password, setPassword] = useState("");
  const [repeat, setRepeat] = useState("");
  const [busy, setBusy] = useState(false);
  const mismatch = repeat.length > 0 && repeat !== password;
  return (
    <Modal
      open
      onClose={onClose}
      title="Generar respaldo completo"
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            disabled={busy || password.length < min || repeat !== password}
            onClick={async () => {
              setBusy(true);
              await onConfirm(password);
              setBusy(false);
            }}
          >
            {busy ? "Iniciando…" : "Generar"}
          </Button>
        </>
      }
    >
      <p className="mb-3 rounded-lg bg-warning-bg px-3 py-2 text-sm text-warning-text">
        Elige una contraseña para proteger el archivo y guárdala en un lugar seguro, aparte del respaldo. No queda en el sistema: sin ella nadie podrá abrirlo.
      </p>
      <div className="flex flex-col gap-3">
        <Input
          label={`Contraseña del respaldo (mínimo ${min} caracteres)`}
          type="password"
          autoComplete="new-password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
        />
        <Input label="Repite la contraseña" type="password" autoComplete="new-password" value={repeat} onChange={(e) => setRepeat(e.target.value)} />
        {mismatch ? <p className="text-sm text-danger-text">Las contraseñas no coinciden.</p> : null}
      </div>
    </Modal>
  );
}
