-- Control de Cambios #57: "Consultar con IA" sobre los documentos de un expediente (solo directivos y administrador).
INSERT INTO permission (code, description) VALUES
    ('DOCUMENT_AI_CONSULT', 'Consultar con IA los documentos de un expediente');

INSERT INTO role_permission (role_id, permission_code)
SELECT r.id, 'DOCUMENT_AI_CONSULT' FROM app_role r WHERE r.code IN ('ADMINISTRATOR', 'DIRECTOR');

-- Cada persona tiene su propia conversación por expediente; nadie más la ve y la puede borrar.
CREATE TABLE document_ai_message (
    id             UUID PRIMARY KEY,
    expediente_id  UUID        NOT NULL REFERENCES expediente (id) ON DELETE CASCADE,
    user_id        UUID        NOT NULL,
    role           VARCHAR(16) NOT NULL,
    status         VARCHAR(16) NOT NULL,
    content        TEXT,
    -- Documentos seleccionados en esa pregunta (nombre y versión), uno por renglón.
    documents      TEXT,
    ai_response_id VARCHAR(120),
    -- Copias temporales en el proveedor de IA: se borran al terminar la respuesta.
    ai_file_ids    TEXT,
    error          TEXT,
    created_at     TIMESTAMPTZ NOT NULL,
    completed_at   TIMESTAMPTZ
);

CREATE INDEX idx_document_ai_message_thread ON document_ai_message (expediente_id, user_id, created_at);
CREATE INDEX idx_document_ai_message_open ON document_ai_message (status) WHERE status IN ('QUEUED', 'PENDING');
