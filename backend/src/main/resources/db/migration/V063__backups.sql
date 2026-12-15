-- Control de Cambios #58: respaldo completo generado desde el panel, con recordatorio y bitácora.
INSERT INTO permission (code, description) VALUES
    ('BACKUP_MANAGE', 'Generar y guardar respaldos completos del sistema');

INSERT INTO role_permission (role_id, permission_code)
SELECT r.id, 'BACKUP_MANAGE' FROM app_role r WHERE r.code = 'ADMINISTRATOR';

-- El archivo no vive aquí: está cifrado en disco temporal del servidor hasta que alguien lo guarda.
CREATE TABLE backup_run (
    id                   UUID PRIMARY KEY,
    status               VARCHAR(16) NOT NULL,
    requested_by_user_id UUID,
    requested_by_name    VARCHAR(160),
    requested_at         TIMESTAMPTZ NOT NULL,
    completed_at         TIMESTAMPTZ,
    -- Cuándo se entregó completo a la persona. Solo entonces cuenta como respaldo exitoso.
    saved_at             TIMESTAMPTZ,
    size_bytes           BIGINT,
    sha256               VARCHAR(64),
    table_count          INTEGER,
    row_count            BIGINT,
    file_count           INTEGER,
    -- Archivos que la base menciona pero que el almacenamiento ya no tiene.
    missing_count        INTEGER,
    missing_files        TEXT,
    error                VARCHAR(1000)
);

CREATE INDEX idx_backup_run_requested ON backup_run (requested_at DESC);

CREATE TABLE backup_log (
    id            UUID PRIMARY KEY,
    backup_id     UUID REFERENCES backup_run (id) ON DELETE CASCADE,
    action        VARCHAR(32) NOT NULL,
    detail        VARCHAR(1000),
    actor_user_id UUID,
    actor_name    VARCHAR(160),
    created_at    TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_backup_log_created ON backup_log (created_at DESC);

-- Un solo renglón. Sin responsable, el recordatorio llega a todos los administradores.
CREATE TABLE backup_settings (
    id                  SMALLINT PRIMARY KEY CHECK (id = 1),
    frequency           VARCHAR(16) NOT NULL,
    responsible_user_id UUID,
    responsible_name    VARCHAR(160)
);

INSERT INTO backup_settings (id, frequency) VALUES (1, 'MONTHLY');
