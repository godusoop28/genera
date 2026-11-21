// Portal público del cliente y liga personal de firma: sin JWT, el token en la
// URL es la credencial (ver backend AGENTS §90-97). No requiere setAccessToken.
import { apiClient, uploadFiles, type UploadProgress } from "@/lib/api/client";
import { prepareUploads } from "@/lib/upload-limits";
import type {
  BackendCivilStatus,
  BackendMaritalRegime,
  DocumentVersionResponse,
  PrivacyConsentResponse,
  PrivacyNoticeResponse,
  PublicClientDataResponse,
  PublicClientDataUpdate,
  PublicDocumentResponse,
  PublicExpedienteResponse,
  PublicParticipantResponse,
  SigningViewResponse,
  SubmitDocumentsResponse,
} from "@/lib/api/types";

export function getPublicExpediente(token: string) {
  return apiClient.get<PublicExpedienteResponse>(`/public/expedientes/${token}`);
}

/** Control de Cambios #2: si el alta siguió sin firmar el aviso, la liga se lo recuerda al cliente. */
export function getPublicPrivacyStatus(token: string) {
  return apiClient.get<{ signed: boolean }>(`/public/expedientes/${token}/privacy-status`);
}

export function getPrivacyNotice(token: string) {
  return apiClient.get<PrivacyNoticeResponse>(`/public/expedientes/${token}/privacy-notice`);
}

export function recordPrivacyConsent(
  token: string,
  mainConsent: boolean,
  secondaryConsent: boolean,
  signatureBase64Png?: string,
) {
  return apiClient.post<PrivacyConsentResponse>(`/public/expedientes/${token}/privacy-consent`, {
    mainConsent,
    secondaryConsent,
    signatureBase64Png,
  });
}

export function getClientData(token: string) {
  return apiClient.get<PublicClientDataResponse>(`/public/expedientes/${token}/client-data`);
}

export function updateClientData(token: string, data: PublicClientDataUpdate) {
  return apiClient.put<PublicClientDataResponse>(`/public/expedientes/${token}/client-data`, data);
}

export function listPublicParticipants(token: string) {
  return apiClient.get<PublicParticipantResponse[]>(`/public/expedientes/${token}/participants`);
}

/** El cliente agrega un copropietario que faltó; se le piden sus documentos. */
export function addPublicCoOwner(token: string, fullName: string) {
  return apiClient.post<PublicParticipantResponse>(`/public/expedientes/${token}/participants`, { fullName });
}

export function renamePublicOwner(token: string, participantId: string, fullName: string) {
  return apiClient.put<PublicParticipantResponse>(`/public/expedientes/${token}/participants/${participantId}`, { fullName });
}

export function removePublicCoOwner(token: string, participantId: string) {
  return apiClient.delete<void>(`/public/expedientes/${token}/participants/${participantId}`);
}

export function declareCivilStatus(
  token: string,
  participantId: string,
  civilStatus: BackendCivilStatus,
  maritalRegime: BackendMaritalRegime | null,
) {
  return apiClient.put<PublicParticipantResponse>(`/public/expedientes/${token}/participants/${participantId}/civil-status`, {
    civilStatus,
    maritalRegime,
  });
}

/** CC#51: correo y teléfono de cada persona que interviene (quedan en sus datos para el contrato). */
export function declareParticipantContact(token: string, participantId: string, email: string | null, phone: string | null) {
  return apiClient.put<PublicParticipantResponse>(`/public/expedientes/${token}/participants/${participantId}/contact`, { email, phone });
}

/** El cliente no reconoce el expediente: la liga se desactiva y queda en la bitácora para el asesor. */
export function reportNotRecognized(token: string) {
  return apiClient.post<void>(`/public/expedientes/${token}/not-recognized`);
}

export function submitDocuments(token: string) {
  return apiClient.post<SubmitDocumentsResponse>(`/public/expedientes/${token}/submit`);
}

export function listPublicDocuments(token: string) {
  return apiClient.get<PublicDocumentResponse[]>(`/public/expedientes/${token}/documents`);
}

export async function uploadPublicDocumentVersion(
  token: string,
  documentId: string,
  files: File[],
  onProgress?: (progress: UploadProgress) => void,
  addressProofKind?: string | null,
) {
  // Control de Cambios #13: qué comprobante de domicilio está subiendo.
  const query = addressProofKind ? `?addressProofKind=${addressProofKind}` : "";
  return uploadFiles<DocumentVersionResponse>(
    `/public/expedientes/${token}/documents/${documentId}/versions${query}`,
    "files",
    await prepareUploads(files),
    onProgress,
  );
}

// --- Firma del contrato (liga personal de cada firmante) ---

export function getSigningView(token: string) {
  return apiClient.get<SigningViewResponse>(`/public/signatures/${token}`);
}

export function signContract(
  token: string,
  request: { typedName: string; signatureImageBase64: string; documentSha256: string; accepted: boolean },
) {
  return apiClient.post<{ signed: boolean; signedAt: string; documentSha256: string }>(`/public/signatures/${token}`, request);
}

// --- CC#33: fotografías de la propiedad ---------------------------------------

export interface PhotoLimits {
  formats: string[];
  maxBytesPerPhoto: number;
  maxPhotos: number;
  maxPerUpload: number;
  remaining: number;
}

export interface PropertyPhoto {
  id: string;
  uploadedBy: "CLIENT" | "STAFF";
  uploadedByName: string | null;
  uploadedAt: string;
  originalFilename: string | null;
  sizeBytes: number;
  selectedForPortal: boolean;
  mainPhoto: boolean;
  portalOrder: number | null;
  url: string | null;
}

export interface PhotosResponse {
  limits: PhotoLimits;
  photos: PropertyPhoto[];
}

export function listPublicPhotos(token: string) {
  return apiClient.get<PhotosResponse>(`/public/expedientes/${token}/photos`);
}

export function uploadPublicPhotos(token: string, files: File[], onProgress?: (progress: UploadProgress) => void) {
  return uploadFiles<PhotosResponse>(`/public/expedientes/${token}/photos`, "files", files, onProgress);
}

/** Control de Cambios #44: quien captura sigue a los documentos sin firmar el aviso por el titular. */
export function deferPublicPrivacy(token: string) {
  return apiClient.post<void>(`/public/expedientes/${token}/privacy-defer`, {});
}

/** Control de Cambios #44: liga exclusiva para firmar el aviso (no da acceso al expediente). */
export interface PrivacySignLinkView {
  noticeVersion: number;
  noticeEffectiveFrom: string;
  noticeSha256: string;
  expiresAt: string;
}

export function getPrivacySignLink(token: string) {
  return apiClient.get<PrivacySignLinkView>(`/public/privacy-sign/${token}`);
}

export function signPrivacyViaLink(token: string, secondaryConsent: boolean, signatureBase64Png: string) {
  return apiClient.post<{ signedAt: string; secondaryPurposesAccepted: boolean }>(`/public/privacy-sign/${token}`, {
    secondaryConsent,
    signatureBase64Png,
  });
}
