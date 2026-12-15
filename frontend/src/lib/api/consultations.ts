import { apiClient } from "@/lib/api/client";

/** Control de Cambios #57: "Consultar con IA" (solo directivos y administrador). */
export interface ConsultationMessage {
  id: string;
  role: "USER" | "ASSISTANT";
  status: "QUEUED" | "PENDING" | "DONE" | "FAILED";
  content?: string | null;
  documents: string[];
  error?: string | null;
  createdAt: string;
}

export interface Consultation {
  available: boolean;
  maxDocuments: number;
  documents: Array<{ id: string; name: string; ready: boolean }>;
  messages: ConsultationMessage[];
}

const path = (expedienteId: string) => `/internal/expedientes/${expedienteId}/ai-consultation`;

export function getConsultation(expedienteId: string) {
  return apiClient.get<Consultation>(path(expedienteId));
}

export function askConsultation(expedienteId: string, question: string, documentIds: string[]) {
  return apiClient.post<Consultation>(path(expedienteId), { question, documentIds });
}

export function clearConsultation(expedienteId: string) {
  return apiClient.delete<void>(path(expedienteId));
}
