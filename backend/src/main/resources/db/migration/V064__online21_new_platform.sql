-- Nueva plataforma de 21Online (API externa RESO, api.genioinmobiliario.com).
-- Genera identifica todo lo de 21Online con un número (BIGINT). Las propiedades
-- que venían de la plataforma anterior conservan su número como ListingKey; las
-- nuevas ("GI-…"), los asesores y los prospectos usan claves de texto: aquí se
-- les asigna un número propio, fuera del rango de la plataforma anterior.
CREATE SEQUENCE online21_key_seq START WITH 9000001;

CREATE TABLE online21_key (
    kind          VARCHAR(16)  NOT NULL,
    id            BIGINT       NOT NULL DEFAULT nextval('online21_key_seq'),
    -- ListingKey, MemberKey o LeadKey; NULL = asesor de la plataforma anterior que aún no se reconoce por correo.
    external_key  VARCHAR(64),
    email         VARCHAR(200),
    PRIMARY KEY (kind, id),
    CONSTRAINT uq_online21_key UNIQUE (kind, external_key)
);

-- Asesores ya vinculados: conservan su número; su MemberKey se completa por correo.
INSERT INTO online21_key (kind, id, email)
SELECT 'MEMBER', online21_user_id, lower(trim(online21_email))
FROM crm_advisor_profile
WHERE online21_user_id IS NOT NULL AND online21_email IS NOT NULL;
