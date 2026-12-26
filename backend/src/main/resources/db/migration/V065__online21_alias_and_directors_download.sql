-- 21Online: una propiedad nueva tiene dos claves (la "GI-…" y la interna de sus fotos) y no siempre llegan
-- juntas. Se guardan las dos para no darle un segundo número si un día viene solo una.
ALTER TABLE online21_key ADD COLUMN alias VARCHAR(64);
CREATE UNIQUE INDEX uq_online21_key_alias ON online21_key (kind, alias) WHERE alias IS NOT NULL;

-- Corrige el #55: además del administrador, descargan los directivos que él autorice por nombre
-- (no todo el rol Director). Se marca en Usuarios y permisos.
ALTER TABLE app_user ADD COLUMN document_download BOOLEAN NOT NULL DEFAULT FALSE;
