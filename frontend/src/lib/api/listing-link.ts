import { apiClient } from "@/lib/api/client";

// Control de Cambios #54: vínculo expediente ↔ propiedad del CRM ↔ publicación de Century 21.
// Contrato del backend: leads.web.ExpedienteListingController.

export type CaptationType = "EXCLUSIVA" | "OPCION";
/** PUBLICATION: lo indica la publicación de 21Online; VERIFIED: verificación manual; PENDING: sin comprobar. */
export type CaptationStatus = "PUBLICATION" | "VERIFIED" | "PENDING";

export interface LinkedExpedienteCard {
  id: string;
  folio: string;
  propertyName: string | null;
  propertyKey: string | null;
  ownerName: string;
}

export interface ListingPropertyCard {
  id: string;
  online21Id: number | null;
  headline: string;
  operation: string | null;
  status: string | null;
  propertyTypeLabel: string | null;
  location: string;
  advisorName: string | null;
  origin: string | null;
  publicationCaptationType: CaptationType | null;
  linkedExpedientes: LinkedExpedienteCard[];
}

export interface ListingLinkView {
  expedienteId: string;
  expedienteFolio: string;
  propertyName: string | null;
  propertyKey: string | null;
  linked: boolean;
  property: ListingPropertyCard | null;
  publicationUrl: string | null;
  captationType: CaptationType | null;
  captationStatus: CaptationStatus;
  verifiedCaptationType: CaptationType | null;
  verifiedByName: string | null;
  verifiedAt: string | null;
  linkedByName: string | null;
  linkedAt: string | null;
  differences: string[];
  canEdit: boolean;
}

export const captationLabels: Record<CaptationType, string> = {
  EXCLUSIVA: "Exclusiva",
  OPCION: "En opción",
};

export function getListingLink(expedienteId: string) {
  return apiClient.get<ListingLinkView>(`/internal/expedientes/${expedienteId}/listing`);
}

export function listListingCandidates(expedienteId: string, q: string) {
  const query = q.trim() ? `?q=${encodeURIComponent(q.trim())}` : "";
  return apiClient.get<ListingPropertyCard[]>(`/internal/expedientes/${expedienteId}/listing/candidates${query}`);
}

export function saveListingLink(expedienteId: string, crmPropertyId: string, publicationUrl: string | null, confirmDuplicate: boolean) {
  return apiClient.put<ListingLinkView>(`/internal/expedientes/${expedienteId}/listing`, { crmPropertyId, publicationUrl, confirmDuplicate });
}

export function verifyListingCaptation(expedienteId: string, captationType: CaptationType | null) {
  return apiClient.put<ListingLinkView>(`/internal/expedientes/${expedienteId}/listing/verification`, { captationType });
}

export function removeListingLink(expedienteId: string) {
  return apiClient.delete<void>(`/internal/expedientes/${expedienteId}/listing`);
}

export function listPropertyExpedientes(propertyId: string) {
  return apiClient.get<LinkedExpedienteCard[]>(`/internal/properties/${propertyId}/expedientes`);
}
