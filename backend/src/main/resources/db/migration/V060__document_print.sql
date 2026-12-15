-- Control de Cambios #55: imprimir con marca de agua, sin descargar el archivo.

-- Solo el administrador conserva la descarga del original (reemplaza lo acordado en el #16 para directivos).
DELETE FROM role_permission rp
 USING app_role r
 WHERE rp.role_id = r.id
   AND r.code = 'DIRECTOR'
   AND rp.permission_code = 'DOCUMENT_DOWNLOAD';

INSERT INTO permission (code, description) VALUES
    ('DOCUMENT_PRINT_AUTHORIZE', 'Responder las solicitudes de los asesores para que el administrador imprima un documento');

INSERT INTO role_permission (role_id, permission_code)
SELECT r.id, 'DOCUMENT_PRINT_AUTHORIZE' FROM app_role r WHERE r.code IN ('ADMINISTRATOR', 'DIRECTOR');

-- Intentos de impresión: se registra quién la inició y cuándo. El navegador no informa si la hoja
-- salió de la impresora, así que nunca se guarda (ni se muestra) como "impreso".
CREATE TABLE document_print_attempt (
    id                  UUID PRIMARY KEY,
    expediente_id       UUID         NOT NULL REFERENCES expediente (id) ON DELETE CASCADE,
    document_id         UUID         NOT NULL,
    document_version_id UUID         NOT NULL,
    document_name       VARCHAR(200) NOT NULL,
    user_id             UUID         NOT NULL,
    user_identity       VARCHAR(320) NOT NULL,
    started_at          TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_document_print_attempt_expediente ON document_print_attempt (expediente_id, started_at DESC);

-- Solicitud de un asesor para que el administrador imprima directamente. Nunca otorga descarga.
CREATE TABLE document_print_request (
    id                  UUID PRIMARY KEY,
    expediente_id       UUID         NOT NULL REFERENCES expediente (id) ON DELETE CASCADE,
    document_id         UUID         NOT NULL,
    document_version_id UUID         NOT NULL,
    document_name       VARCHAR(200) NOT NULL,
    status              VARCHAR(16)  NOT NULL,
    note                VARCHAR(1000),
    requested_by        UUID         NOT NULL,
    requested_by_name   VARCHAR(160),
    requested_at        TIMESTAMPTZ  NOT NULL,
    decided_by          UUID,
    decided_by_name     VARCHAR(160),
    decided_at          TIMESTAMPTZ,
    decision_note       VARCHAR(1000)
);

CREATE INDEX idx_document_print_request_expediente ON document_print_request (expediente_id, requested_at DESC);
