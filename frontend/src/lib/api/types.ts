// Tipos que reflejan las respuestas REALES del backend (ver /backend/src/main/java/com/c21genera/**/web/*Dtos.java).
// No confundir con src/types/expediente.ts, que es el modelo del prototipo mock.

export type BackendExpedienteStatus =
  | "DRAFT"
  | "WAITING_PRIVACY"
  | "WAITING_DOCUMENTS"
  | "DOCUMENTS_RECEIVED"
  | "UNDER_REVIEW"
  | "CORRECTIONS_REQUESTED"
  | "DOCUMENTS_APPROVED"
  | "RECEPTION_SIGNED"
  | "CONTRACT_PREPARATION"
  | "READY_FOR_SIGNATURE"
  | "CONTRACT_SIGNED"
  | "PROPERTY_ACCEPTED"
  | "PROPERTY_REJECTED"
  | "CLOSED";

export type BackendPersonType = "FISICA" | "MORAL";
export type BackendSignerCharacter = "PROPIETARIO" | "COPROPIETARIO" | "APODERADO" | "REPRESENTANTE_LEGAL";
export type BackendAccreditationType = "ESCRITURA_PUBLICA" | "CONTRATO_PRIVADO";
export type BackendPropertyCaseType = "HOUSING" | "DEPARTMENT" | "RESIDENTIAL_LAND" | "COMMERCIAL";
/** Control de Cambios #24: operación del inmueble. */
export type BackendOperationType = "SALE" | "RENT";
export type BackendPropertyLegalStatus = "LIBRE_GRAVAMEN" | "CON_GRAVAMEN" | "EN_REVISION";
export type BackendParticipantRole = "OWNER" | "CO_OWNER" | "ATTORNEY" | "LEGAL_REPRESENTATIVE";
export type BackendCivilStatus = "SOLTERO" | "CASADO" | "UNION_LIBRE" | "DIVORCIADO" | "VIUDO";
export type BackendMaritalRegime = "SOCIEDAD_CONYUGAL" | "SEPARACION_DE_BIENES";
export type BackendIdDocumentType = "INE" | "PASAPORTE" | "CEDULA_PROFESIONAL" | "FM2_RESIDENTE";

export interface AuthResponse {
  accessToken: string;
  accessTokenExpiresAt: string;
  refreshToken: string;
}

export interface MeResponse {
  id: string;
  name: string;
  email: string;
  role: string;
  permissions: string[];
}

/** Datos individuales de cada propietario / copropietario / representante / apoderado. */
export interface ParticipantDetails {
  nationality: string | null;
  idDocumentType: BackendIdDocumentType | null;
  idDocumentNumber: string | null;
  idDocumentIssuer: string | null;
  birthDate: string | null;
  civilStatus: BackendCivilStatus | null;
  maritalRegime: BackendMaritalRegime | null;
  rfc: string | null;
  curp: string | null;
  email: string | null;
  phone: string | null;
  address: string | null;
}

export interface ParticipantResponse extends ParticipantDetails {
  id: string;
  role: BackendParticipantRole;
  fullName: string;
  ordinal: number;
}

export interface ParticipantRequest extends Partial<ParticipantDetails> {
  role: BackendParticipantRole;
  fullName: string;
}

export interface ExpedienteResponse {
  id: string;
  folio: string;
  /** Control de Cambios #27: clave estructurada del inmueble (p. ej. "CVEA03"); null = sin asignar. */
  propertyKey: string | null;
  ownerDisplayName: string;
  status: BackendExpedienteStatus;
  personType: BackendPersonType;
  signerCharacter: BackendSignerCharacter;
  signedByAttorney: boolean;
  accreditationType: BackendAccreditationType;
  condominiumRegime: boolean;
  propertyCaseType: BackendPropertyCaseType;
  /** Control de Cambios #26: catálogo de inmuebles. Sin subcategoría = pendiente de clasificación. */
  propertyCategoryId: string | null;
  propertyCategoryName: string | null;
  propertySubtypeId: string | null;
  propertySubtypeName: string | null;
  propertyTypeDetail: string | null;
  /** "Habitacional → Casa en condominio" (o "Terrenos → Pendiente de clasificación"). */
  propertyTypeLabel: string | null;
  operationType: BackendOperationType;
  declaredLegalStatus: BackendPropertyLegalStatus;
  propertyAddress: string | null;
  propertyReference: string | null;
  /** Control de Cambios #24: asesor responsable (null = sin asignar). */
  assignedAdvisorId: string | null;
  assignedAdvisorName: string | null;
  decisionReason: string | null;
  decidedByUserId: string | null;
  decidedAt: string | null;
  createdByUserId: string;
  correctable: boolean;
  createdAt: string;
  updatedAt: string;
  /** Archivado: null = activo. */
  archivedAt: string | null;
  archiveReason: string | null;
  /** CC#32: fecha (AAAA-MM-DD) en que se completó el seguimiento de cierre; null = no está cerrada. */
  closingCompletedOn: string | null;
}

export interface RequirementResponse {
  requirementCode: string;
  type: string;
  required: boolean;
  conditional: boolean;
  participantId: string | null;
}

export interface ChangeResponse {
  id: string;
  changedAt: string;
  actorType: string;
  actorName: string | null;
  actorRole: string | null;
  section: string;
  field: string;
  oldValue: string | null;
  newValue: string | null;
  reason: string | null;
}

export interface CompanyData {
  companyType?: string | null;
  rfc?: string | null;
  instrumentNumber?: string | null;
  instrumentDate?: string | null;
  notaryTitle?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  notaryName?: string | null;
  commerceRegistryPlace?: string | null;
  mercantileFolio?: string | null;
}

export interface RepresentationData {
  capacity?: string | null;
  instrumentNumber?: string | null;
  instrumentDate?: string | null;
  notaryTitle?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  notaryName?: string | null;
  registryPlace?: string | null;
  registryFolio?: string | null;
}

export interface DeedData {
  number?: string | null;
  date?: string | null;
  notaryName?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  registryData?: string | null;
  /** Control de Cambios #19: fecha de inscripción en el Registro Público de la Propiedad. */
  registryDate?: string | null;
}

export interface PrivateContractData {
  sellerName?: string | null;
  buyerName?: string | null;
  date?: string | null;
  ratificationDate?: string | null;
  ratifiedBefore?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  notaryName?: string | null;
  registryDate?: string | null;
  registryPlace?: string | null;
  realFolio?: string | null;
}

export interface CondominiumData {
  deedNumber?: string | null;
  date?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  notaryName?: string | null;
  registryDate?: string | null;
  realFolio?: string | null;
}

/** Dato detectado por la revisión automática en un documento del expediente. */
export interface ExpedienteObservationResponse {
  id: string;
  documentId: string;
  documentType: string;
  participantId: string | null;
  documentStatus: string;
  fieldName: string;
  value: string;
  confirmed: boolean;
  confidence: number | null;
}

export interface LegalDetails {
  company?: CompanyData | null;
  representation?: RepresentationData | null;
  deed?: DeedData | null;
  privateContract?: PrivateContractData | null;
  condominium?: CondominiumData | null;
  propertyChecklist?: Record<string, boolean> | null;
  advertisingMedia?: string | null;
  /** Control de Cambios #48: a qué terreno o parte corresponde la escritura principal. */
  deedLabel?: string | null;
  deedIncludesConstruction?: boolean | null;
  /** Control de Cambios #48: otras escrituras de la operación, cada una ligada a su documento. */
  additionalDeeds?: AdditionalDeed[] | null;
}

/** Control de Cambios #48: una escritura más (otro terreno o la construcción) con sus propios datos. */
export interface AdditionalDeed {
  documentId: string;
  label?: string | null;
  includesConstruction?: boolean | null;
  /** false = no se lista en el contrato. */
  includeInContract?: boolean | null;
  number?: string | null;
  date?: string | null;
  notaryName?: string | null;
  notaryNumber?: string | null;
  notaryPlace?: string | null;
  registryData?: string | null;
  registryDate?: string | null;
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ActivityResponse {
  id: string;
  occurredAt: string;
  category: string;
  action: string | null;
  actorType: "CLIENT" | "STAFF" | "SYSTEM" | "UNKNOWN" | null;
  actorName: string | null;
  actorRole: string | null;
  documentId: string | null;
  documentLabel: string | null;
  message: string;
}

export interface NotificationResponse {
  id: string;
  kind: string;
  recipient: string;
  subject: string;
  status: "QUEUED" | "SENT" | "RETRYING" | "FAILED" | "SKIPPED";
  attempts: number;
  lastError: string | null;
  createdAt: string;
  sentAt: string | null;
}

export interface ComplianceCheckItemResponse {
  code: string;
  passed: boolean;
  detail: string;
}

export interface ComplianceChecklistResponse {
  expedienteId: string;
  allPassed: boolean;
  items: ComplianceCheckItemResponse[];
}

export interface ClosingCaseResponse {
  id: string;
  expedienteId: string;
  status: "OPEN" | "IN_PROGRESS" | "COMPLETED";
  contractDelivered: boolean;
  contractDeliveredAt: string | null;
  signedContractId: string | null;
  /** CC#32: fecha de cierre (AAAA-MM-DD) cuando el seguimiento se completó. */
  closedOn: string | null;
}

export interface ClosingTaskResponse {
  id: string;
  code: string;
  title: string;
  dueDate: string | null;
  done: boolean;
  doneAt: string | null;
  doneByUserId: string | null;
  doneNote: string | null;
}

export interface ClosingNoteResponse {
  id: string;
  authorUserId: string;
  note: string;
  createdAt: string;
}

export interface ProblemDetailBody {
  title?: string;
  detail?: string;
  code?: string;
  status?: number;
}

export type BackendDocumentStatus =
  | "PENDING"
  | "UPLOADED"
  | "READY_FOR_REVIEW"
  | "ACCEPTED"
  | "RETURNED"
  | "REJECTED"
  | "REPLACED"
  | "NOT_APPLICABLE";

export type BackendProcessingStatus = "QUEUED" | "PROCESSING" | "QUALITY_FAILED" | "PROCESSED" | "FAILED";

export type ReturnReasonCode =
  | "BLURRY_IMAGE"
  | "INCOMPLETE_DOCUMENT"
  | "EXPIRED_DOCUMENT"
  | "ILLEGIBLE_INFORMATION"
  | "WRONG_DOCUMENT"
  | "MISSING_PAGE"
  | "OTHER";

export interface LatestVersionSummary {
  id: string;
  versionNumber: number;
  uploadedAt: string;
  uploadedVia: "PUBLIC_PORTAL" | "INTERNAL";
  uploadedByName: string | null;
  processingStatus: BackendProcessingStatus;
  processingError: string | null;
  aiTypeMatches: boolean | null;
  aiLegible: boolean | null;
  aiDetectedKind: string | null;
  aiObservations: string | null;
  aiAssessedAt: string | null;
  /** Lo único que impide aceptar sin excepción: que no se pueda leer. */
  blockingIssues: string[];
  /** Avisos para el revisor que NO impiden aceptar. */
  warnings: string[];
  qualityLevel: "ACCEPTED" | "ACCEPTED_WITH_WARNINGS" | "UNREADABLE" | null;
  aiPagesAnalyzed: number | null;
  aiPagesTotal: number | null;
  aiFieldsExpected: number | null;
  aiFieldsFound: number | null;
  /** La IA no respondió tras los reintentos: verificar visualmente o reprocesar. */
  aiCheckFailed: boolean;
}

/** Estado de punta a punta del documento (procesamiento + extracción + revisión). */
export type DocumentPipelineStatus =
  | "UPLOADED"
  | "PROCESSING"
  | "EXTRACTION_COMPLETE"
  | "EXTRACTION_PARTIAL"
  | "REQUIRES_REVIEW"
  | "ACCEPTED"
  | "ERROR";

export interface DocumentResponse {
  id: string;
  expedienteId: string;
  requirementCode: string;
  type: string;
  participantId: string | null;
  required: boolean;
  /** El cliente puede subirlo después: no impide su primera entrega. */
  deferred: boolean;
  /** Por qué el asesor no lo pidió en la primera entrega. */
  deferralReason: string | null;
  status: BackendDocumentStatus;
  currentVersionNumber: number;
  notApplicableJustification: string | null;
  notApplicableAt: string | null;
  lastReviewDecision: "ACCEPTED" | "RETURNED" | "REJECTED" | null;
  lastReviewReasonCode: ReturnReasonCode | null;
  lastReviewComment: string | null;
  lastReviewedAt: string | null;
  latestVersion: LatestVersionSummary | null;
  pipelineStatus: DocumentPipelineStatus | null;
  /** Nombre capturado si se agregó a mano porque no está en el listado. */
  customName?: string | null;
  /** Falta, pero se aprobó como excepción: no bloquea y se entrega después. */
  exceptionNote?: string | null;
  exceptionAt?: string | null;
  /** Se pidió una versión actualizada al cliente. */
  updateRequestNote?: string | null;
  updateRequestedAt?: string | null;
  /** Control de Cambios #13: qué comprobante de domicilio se entregó. */
  addressProofKind?: AddressProofKind | null;
  /** Control de Cambios #14: el asesor lo marcó "Pendiente" (no bloquea; al subirse queda "Entregado"). */
  markedPending?: boolean;
  pendingNote?: string | null;
  pendingDueDate?: string | null;
  pendingAt?: string | null;
}

/** Control de Cambios #13: comprobantes de domicilio aceptados. */
export type AddressProofKind = "ELECTRICITY" | "BANK_STATEMENT" | "TELMEX" | "PHONE" | "INTERNET";

export interface PublicDocumentResponse {
  id: string;
  type: string;
  participantId: string | null;
  required: boolean;
  /** Se lo pidieron para después: no impide enviar lo demás. */
  deferred: boolean;
  status: BackendDocumentStatus;
  currentVersionNumber: number;
  correctionReasonCode: ReturnReasonCode | null;
  correctionComment: string | null;
  qualityIssue: string | null;
  looksLikeWrongDocument: boolean;
  processing: boolean;
  customName?: string | null;
  /** El asesor aprobó que lo entregue después: no impide enviar. */
  exception?: boolean;
  /** Se le pidió una versión actualizada: qué debe actualizar. */
  updateRequestNote?: string | null;
  /** Control de Cambios #13: qué comprobante de domicilio entregó. */
  addressProofKind?: AddressProofKind | null;
  /** Control de Cambios #14: el asesor lo dejó pendiente (se entrega después). */
  markedPending?: boolean;
}

export interface DocumentVersionResponse {
  id: string;
  documentId: string;
  versionNumber: number;
  uploadedAt: string;
  uploadedVia: string;
  uploadedByName: string | null;
  processingStatus: BackendProcessingStatus;
  processingError: string | null;
  /** Se eliminó con "Eliminar archivo": ya no es la vigente (se conserva para auditoría). */
  removedAt: string | null;
}

export interface ReviewHistoryResponse {
  id: string;
  documentVersionId: string;
  decision: "ACCEPTED" | "RETURNED" | "REJECTED";
  reasonCode: ReturnReasonCode | null;
  comment: string | null;
  reviewedBy: string;
  reviewedAt: string;
  overrideJustification: string | null;
  overriddenIssues: string | null;
}

export interface DownloadResponse {
  url: string;
}

export interface ViewerResponse {
  pageCount: number;
  /** Solo el administrador y los directivos que él autorice descargan el original; imprimir con marca de agua lo puede cualquiera que lo consulte (CC#55). */
  canDownload: boolean;
}

export interface ExtractedFieldObservationResponse {
  id: string;
  documentId: string;
  documentVersionId: string;
  fieldName: string;
  detectedValue: string | null;
  confirmedValue: string | null;
  origin: string;
  confidence: number | null;
  updatedAt: string;
  /** Página del documento donde se leyó el dato (1 = primera). */
  sourcePage: number | null;
  /** Dato útil fuera del esquema del tipo: fieldName = "extra.<etiqueta>". */
  extra: boolean;
  /** Control de Cambios #19: valores posibles cuando el documento trae varios (antecedentes). */
  alternatives?: FieldAlternative[];
  confirmedByName?: string | null;
  confirmedAt?: string | null;
}

export interface FieldAlternative {
  value: string;
  context: string | null;
  page: number | null;
}

/** Control de Cambios #15: cotejo de superficies del condominio. */
export interface CondominiumAreaComparison {
  key: string;
  field: string;
  label: string;
  condominiumRegime: string | null;
  deed: string | null;
  propertyTax: string | null;
  consistent: boolean;
}

export type ConflictSeverity = "INFO" | "WARNING" | "CRITICAL";

export interface DataConflictResponse {
  id: string;
  fieldName: string;
  description: string;
  resolved: boolean;
  resolvedAutomatically: boolean;
  resolutionNote: string | null;
  resolvedByUserId: string | null;
  detectedAt: string;
  resolvedAt: string | null;
  severity: ConflictSeverity;
  /** Control de Cambios #17: "Autorizada por ..." */
  resolvedByName?: string | null;
}

export type ContractGenerationStatus =
  | "DRAFT_INCOMPLETE"
  | "GENERATED"
  | "PARTIALLY_SIGNED"
  | "SIGNED"
  | "DELIVERED"
  | "SUPERSEDED";

export interface ContractSignatureResponse {
  id: string;
  party: "CLIENT" | "INTERMEDIARY";
  participantId: string | null;
  signerName: string;
  signerCapacity: string;
  hasEmail: boolean;
  status: "PENDING" | "SIGNED" | "VOIDED";
  method: "ELECTRONIC_SIMPLE" | "AUTOGRAPH_SCAN" | null;
  requestedAt: string;
  signedAt: string | null;
  linkExpiresAt: string | null;
  documentSha256: string | null;
  ipAddress: string | null;
  typedName: string | null;
  evidenceSha256: string | null;
  registeredByUserId: string | null;
  voidedReason: string | null;
}

export interface ContractGenerationResponse {
  id: string;
  expedienteId: string;
  versionNumber: number;
  generatedAt: string;
  generatedBy: string;
  documentSha256: string | null;
  status: ContractGenerationStatus;
  variantSummary: string | null;
  missingItems: string[];
  hasPdf: boolean;
  hasSignedPackage: boolean;
  signedAt: string | null;
  deliveredAt: string | null;
  deliveryMethod: string | null;
  supersededAt: string | null;
  supersededReason: string | null;
  signatures: ContractSignatureResponse[];
  draft?: boolean;
  /** CC#60: cuándo se envió a firma; sin valor = en revisión. */
  releasedAt?: string | null;
  /** Por qué no se puede descargar ni enviar a firma (qué visto bueno falta); sin valor = se puede. */
  blockedReason?: string | null;
}

export interface SigningLinkResponse {
  signatureId: string;
  signerName: string;
  signerCapacity: string;
  url: string;
  expiresAt: string;
  emailed: boolean;
}

export interface GenerateContractResponse {
  contract: ContractGenerationResponse;
  signingLinks: SigningLinkResponse[];
}

export interface ContractReadinessResponse {
  /** Se puede enviar a firma: no falta nada indispensable. Un borrador se puede generar siempre. */
  ready: boolean;
  /** Indispensable del proceso (documentos, recepción, privacidad, firmantes, inconsistencias críticas). */
  blockers: string[];
  /** Datos indispensables del contrato. */
  missingData: string[];
  /** Datos secundarios: quedan en blanco para llenarse a mano; no bloquean. */
  reviewItems: string[];
  /** Posibles inconsistencias no críticas entre documentos. */
  inconsistencies: string[];
  variant: string;
}

export interface UploadLimitsResponse {
  maxFileSizeBytes: number;
  maxFilesPerRequest: number;
  allowedMimeTypes: string[];
}

export interface DraftResponse {
  formKey: string;
  payload: string;
  updatedAt: string;
}

export interface ContractCalculationsResponse {
  price: string;
  priceWritten: string;
  commission: string;
  vat: string;
  totalCommissionWithVat: string;
  penaltyBase: string;
  penaltyVat: string;
  /** Pena convencional total, con IVA incluido. */
  penalty: string;
  exclusivityDays: number;
  exclusivityEndDate: string;
}

export interface SigningViewResponse {
  folio: string;
  versionNumber: number;
  generatedAt: string;
  signerName: string;
  signerCapacity: string;
  documentSha256: string;
  pdfUrl: string;
  consentText: string;
  alreadySigned: boolean;
}

export interface PublicLinkStatusResponse {
  createdAt: string;
  expiresAt: string | null;
  revokedAt: string | null;
  lastUsedAt: string | null;
  usable: boolean;
}

// --- Portal público del cliente (sin cuenta, autenticado por token en la URL) ---

export interface PublicExpedienteResponse {
  folio: string;
  status: BackendExpedienteStatus;
  personType: BackendPersonType;
  maskedOwnerName: string;
  maskedPropertyAddress: string;
  /** CC#34: venta o renta (el precio sugerido solo se pide en una venta). */
  operationType?: BackendOperationType;
}

export interface PublicParticipantResponse {
  id: string;
  role: BackendParticipantRole;
  displayName: string;
  civilStatus: BackendCivilStatus | null;
  maritalRegime: BackendMaritalRegime | null;
  /** CC#51: contacto de la persona (lo que capturó el cliente o el equipo). */
  email?: string | null;
  phone?: string | null;
}

export interface PublicClientDataResponse {
  email: string | null;
  phone: string | null;
  notificationAddress: string | null;
  civilStatus: BackendCivilStatus | null;
  /** CC#34: precio de venta sugerido por el cliente (MXN, informativo). */
  suggestedPrice: string | number | null;
}

/** CC#34: clearSuggestedPrice = true borra el precio sugerido cuando el cliente deja el campo vacío. */
export type PublicClientDataUpdate = Partial<Omit<PublicClientDataResponse, "suggestedPrice">> & {
  suggestedPrice?: string | null;
  clearSuggestedPrice?: boolean;
};

export interface PrivacyNoticeResponse {
  templateId: string;
  type: string;
  version: number;
  sha256: string;
  effectiveFrom: string;
}

export interface PrivacyConsentResponse {
  mainPurposesAccepted: boolean;
  secondaryPurposesAccepted: boolean;
  acceptedAt: string;
  hasSignature: boolean;
}

export interface ManualClientDataResponse {
  civilStatus: BackendCivilStatus | null;
  authorizedPrice: string | number | null;
  email: string | null;
  phone: string | null;
  notificationAddress: string | null;
  visitInstructions: string | null;
  marketingDataAuthorized: boolean | null;
  receiveAdsAuthorized: boolean | null;
  additionalServicesRequested: string | null;
  bedrooms: number | null;
  bathrooms: number | null;
  parkingSpots: number | null;
  conservationStatus: string | null;
  availableServices: string | null;
  relevantFeatures: string | null;
  contractSignatureDate: string | null;
  landAreaM2: string | number | null;
  builtAreaM2: string | number | null;
  /** CC#34: precio de venta sugerido por el cliente desde su liga (MXN, informativo). */
  suggestedPrice: string | number | null;
}

export interface SubmitDocumentsResponse {
  submitted: boolean;
  status: BackendExpedienteStatus;
}

export interface EmailAttachmentPreview {
  fileName: string;
  /** Solo viene para quien puede descargar originales. */
  downloadUrl?: string | null;
}

export type BackendRoleCode = "ADMINISTRATOR" | "DIRECTOR" | "ADVISOR" | "DOCUMENT_REVIEWER";
/** Control de Cambios #25: PENDING = aún no define su contraseña; OFFBOARDED = dada de baja (definitivo). */
export type BackendUserStatus = "PENDING" | "ACTIVE" | "INACTIVE" | "OFFBOARDED";

export interface UserResponse {
  id: string;
  name: string;
  email: string;
  roleCode: BackendRoleCode;
  roleName: string;
  status: BackendUserStatus;
  lastActivityAt: string | null;
  /** Bloqueada ahora por intentos fallidos de acceso (hasta lockedUntil). */
  locked: boolean;
  lockedUntil: string | null;
  passwordChangedAt: string | null;
  offboardedAt: string | null;
  createdAt: string | null;
  /** Directivo autorizado a descargar documentos (el administrador siempre puede). */
  documentDownload: boolean;
}

/** Enlace de un solo uso para definir contraseña: solo se muestra una vez. */
export interface SetupLinkResponse {
  url: string;
  expiresAt: string;
  purpose: "INVITE" | "RESET";
}

export interface CreatedUserResponse {
  user: UserResponse;
  link: SetupLinkResponse;
}

export interface WorkloadItem {
  label: string;
  count: number;
}

export interface AuditEventResponse {
  id: string;
  occurredAt: string;
  eventType: string;
  aggregateType: string;
  aggregateId: string;
  actorType: string;
  actorUserId: string | null;
  actorName: string | null;
  actorRole: string | null;
  summary: string;
}

export interface RoleResponse {
  id: string;
  code: BackendRoleCode;
  name: string;
  description: string;
  permissions: string[];
}

export interface PermissionResponse {
  code: string;
  description: string;
}

export interface EmailPreviewResponse {
  subject: string;
  body: string;
  attachments: EmailAttachmentPreview[];
  documentTypesWithoutFile: string[];
}
