import { apiClient } from "@/lib/api/client";

/** Control de Cambios #58: respaldo completo. */
export interface BackupRun {
  id: string;
  /** READY = generado pero sin guardar: todavía no cuenta como respaldo. */
  status: "RUNNING" | "READY" | "SAVED" | "FAILED" | "EXPIRED";
  requestedByName?: string | null;
  requestedAt: string;
  completedAt?: string | null;
  savedAt?: string | null;
  sizeBytes?: number | null;
  tableCount?: number | null;
  rowCount?: number | null;
  fileCount?: number | null;
  missingCount?: number | null;
  error?: string | null;
  fileAvailable: boolean;
}

export interface Backups {
  lastSuccessfulAt?: string | null;
  frequency: "MONTHLY" | "WEEKLY";
  responsibleUserId?: string | null;
  minPasswordLength: number;
  candidates: Array<{ id: string; name: string }>;
  runs: BackupRun[];
  history: Array<{ action: string; detail?: string | null; actorName?: string | null; createdAt: string }>;
}

const BASE = "/internal/backups";

export function getBackups() {
  return apiClient.get<Backups>(BASE);
}

export function startBackup(password: string) {
  return apiClient.post<BackupRun>(BASE, { password });
}

export function updateBackupSettings(frequency: Backups["frequency"], responsibleUserId: string | null) {
  return apiClient.put<Backups>(`${BASE}/settings`, { frequency, responsibleUserId });
}

interface SavePickerWindow {
  showSaveFilePicker?: (options: { suggestedName: string }) => Promise<{ createWritable: () => Promise<WritableStream<Uint8Array>>; getFile: () => Promise<File> }>;
}

/**
 * Guarda el archivo donde elija la persona. Donde el navegador lo permite (Chrome, Edge) se escribe
 * directo en esa ubicación y se comprueba que quedó completo; en los demás se usa la descarga normal
 * y el servidor anota si la entregó completa.
 */
export async function saveBackup(run: BackupRun): Promise<"saved" | "browser" | "cancelled"> {
  const picker = (window as unknown as SavePickerWindow).showSaveFilePicker;
  const link = (confirmedByClient: boolean) => apiClient.post<{ url: string; filename: string }>(`${BASE}/${run.id}/link`, { confirmedByClient });
  if (!picker) {
    const { url, filename } = await link(false);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    a.click();
    return "browser";
  }
  let handle;
  try {
    // Primero la ubicación: el navegador solo abre la ventana justo después del clic.
    handle = await picker.call(window, { suggestedName: `respaldo-genera-${run.requestedAt.slice(0, 10)}.c21backup` });
  } catch (err) {
    if (err instanceof DOMException && err.name === "AbortError") return "cancelled";
    throw err;
  }
  try {
    const { url } = await link(true);
    const response = await fetch(url);
    if (!response.ok || !response.body) throw new Error("El servidor no entregó el respaldo.");
    await response.body.pipeTo(await handle.createWritable());
    const written = await handle.getFile();
    if (written.size !== run.sizeBytes) throw new Error("El archivo quedó incompleto.");
  } catch (err) {
    await apiClient.post<void>(`${BASE}/${run.id}/save-failed`).catch(() => undefined);
    throw err;
  }
  await apiClient.post<void>(`${BASE}/${run.id}/saved`);
  return "saved";
}
