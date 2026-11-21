-- Control de Cambios #54: cada expediente se vincula con su propiedad del CRM
-- (que a su vez es la publicación de 21Online / Century 21). El tipo de
-- captación (exclusiva u opción) se toma de la publicación; si no viene o no se
-- ha comprobado, se puede registrar una verificación manual. Un expediente
-- tiene a lo más un vínculo; una propiedad puede quedar ligada a más de un
-- expediente solo si se confirma la advertencia de duplicado.
CREATE TABLE expediente_listing_link (
    id                        UUID PRIMARY KEY,
    expediente_id             UUID         NOT NULL UNIQUE REFERENCES expediente (id) ON DELETE CASCADE,
    crm_property_id           UUID         NOT NULL REFERENCES crm_property (id) ON DELETE CASCADE,
    publication_url           VARCHAR(500),
    verified_captation_type   VARCHAR(16),
    verified_by_name          VARCHAR(200),
    verified_at               TIMESTAMPTZ,
    linked_by_user_id         UUID,
    linked_by_name            VARCHAR(200),
    linked_at                 TIMESTAMPTZ  NOT NULL,
    updated_at                TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_expediente_listing_link_property ON expediente_listing_link (crm_property_id);
