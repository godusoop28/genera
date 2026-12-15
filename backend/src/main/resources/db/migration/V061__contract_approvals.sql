-- Control de Cambios #60: vistos buenos de documentos y de contrato antes de descargar o enviar a firma.

-- La versión para firma ahora se genera primero "en revisión" y se envía a firma en un paso aparte.
ALTER TABLE contract_generation
    ADD COLUMN draft          BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN released_at    TIMESTAMPTZ,
    ADD COLUMN legacy_release BOOLEAN NOT NULL DEFAULT FALSE;

-- Antes, toda versión para firma creaba sus firmas al generarse; un borrador nunca.
UPDATE contract_generation c
   SET draft = TRUE
 WHERE NOT EXISTS (SELECT 1 FROM contract_signature s WHERE s.contract_generation_id = c.id)
   AND c.status IN ('DRAFT_INCOMPLETE', 'SUPERSEDED');

-- Lo ya enviado a firma antes de este cambio se conserva como enviado, SIN registrarlo como aprobado:
-- legacy_release lo distingue. El cliente puede terminar de firmar su liga; lo que haga el personal
-- (descargar, emitir otra liga, firmar o registrar la firma autógrafa) ya pide los dos vistos buenos.
UPDATE contract_generation
   SET released_at = generated_at, legacy_release = TRUE
 WHERE draft = FALSE;

-- Qué cuenta tiene cada facultad. Vacía a propósito: la asigna el administrador en Configuración.
CREATE TABLE contract_approver (
    kind                VARCHAR(16) PRIMARY KEY,
    user_id             UUID         NOT NULL,
    user_name           VARCHAR(160) NOT NULL,
    assigned_by_user_id UUID,
    assigned_by_name    VARCHAR(160),
    assigned_at         TIMESTAMPTZ  NOT NULL
);

-- Historial: cada solicitud, visto bueno, devolución o invalidación es una fila nueva; nunca se edita.
CREATE TABLE contract_approval_event (
    id                     UUID PRIMARY KEY,
    expediente_id          UUID        NOT NULL REFERENCES expediente (id) ON DELETE CASCADE,
    kind                   VARCHAR(16) NOT NULL,
    action                 VARCHAR(16) NOT NULL,
    contract_generation_id UUID REFERENCES contract_generation (id) ON DELETE CASCADE,
    contract_version       INTEGER,
    -- Documentos: huella del conjunto revisado. Contrato: huella SHA-256 del PDF revisado.
    reviewed_fingerprint   VARCHAR(64),
    reviewed_items         TEXT,
    note                   VARCHAR(1000),
    actor_user_id          UUID,
    actor_name             VARCHAR(160),
    created_at             TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_contract_approval_event ON contract_approval_event (expediente_id, kind, created_at DESC);

INSERT INTO permission (code, description) VALUES
    ('CONTRACT_APPROVER_ASSIGN', 'Elegir qué cuenta da el visto bueno de documentos y cuál el del contrato');

INSERT INTO role_permission (role_id, permission_code)
SELECT r.id, 'CONTRACT_APPROVER_ASSIGN' FROM app_role r WHERE r.code = 'ADMINISTRATOR';
