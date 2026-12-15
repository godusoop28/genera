import { apiClient, getBlob } from "@/lib/api/client";
import type { GenerateContractResponse, ViewerResponse } from "@/lib/api/types";

/** Control de Cambios #60: vistos buenos de documentos y de contrato. */
export type ApprovalKind = "DOCUMENTS" | "CONTRACT";
export type ApprovalStatus = "PENDING_REVIEW" | "NEEDS_CORRECTIONS" | "APPROVED";

export interface ApprovalStep {
  id: string;
  kind: ApprovalKind;
  action: "REQUESTED" | "APPROVED" | "RETURNED" | "INVALIDATED";
  contractVersion?: number | null;
  items: string[];
  note?: string | null;
  actorName?: string | null;
  createdAt: string;
}

export interface Approval {
  kind: ApprovalKind;
  status: ApprovalStatus;
  /** Ya se pidió la revisión (no es un visto bueno). */
  requested: boolean;
  approverName?: string | null;
  /** Quien consulta es la persona que puede dar este visto bueno. */
  mine: boolean;
  contractId?: string | null;
  contractVersion?: number | null;
  /** Huella de lo que se está viendo: se manda al aprobar para no aprobar algo que cambió. */
  token?: string | null;
  items: string[];
  last?: ApprovalStep | null;
  unavailableReason?: string | null;
}

export interface Approvals {
  documents: Approval;
  contract: Approval;
  cleared: boolean;
  history: ApprovalStep[];
}

export function getApprovals(expedienteId: string) {
  return apiClient.get<Approvals>(`/internal/expedientes/${expedienteId}/approvals`);
}

export function actOnApproval(expedienteId: string, approval: Approval, action: "request" | "approve" | "return", note = "") {
  return apiClient.post<Approvals>(`/internal/expedientes/${expedienteId}/approvals/${approval.kind}/${action}`, {
    token: approval.token ?? null,
    note: note.trim() || null,
  });
}

export function sendContractToSignature(contractId: string) {
  return apiClient.post<GenerateContractResponse>(`/internal/contracts/${contractId}/send-to-signature`);
}

/** El contrato se lee en el visor, sin descargarlo. */
export async function getContractViewer(contractId: string): Promise<ViewerResponse> {
  const { pageCount } = await apiClient.get<{ pageCount: number }>(`/internal/contracts/${contractId}/view`);
  return { pageCount, canDownload: false };
}

export function getContractViewerPage(contractId: string, page: number) {
  return getBlob(`/internal/contracts/${contractId}/view/pages/${page}`);
}

export interface ContractApprovers {
  approvers: Array<{ kind: ApprovalKind; userId: string; userName: string; assignedByName?: string | null; assignedAt: string }>;
  candidates: Array<{ id: string; name: string; email: string }>;
}

export function getContractApprovers() {
  return apiClient.get<ContractApprovers>(`/internal/contract-approvers`);
}

export function assignContractApprover(kind: ApprovalKind, userId: string) {
  return apiClient.put<ContractApprovers>(`/internal/contract-approvers/${kind}`, { userId });
}
