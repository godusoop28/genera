-- Todo terreno (categoría «Terrenos» o subcategoría «Terreno …»: rústico, comercial, agrícola,
-- industrial…) normalmente no tiene recibos de luz ni agua. Antes solo el «Terreno habitacional»
-- los dejaba opcionales y a los demás la liga del cliente no les dejaba enviar sin ellos.
-- Se alinean los expedientes existentes con DocumentRequirementPolicy (se pueden cargar si existen).
UPDATE document d
   SET required = FALSE,
       updated_at = now()
  FROM expediente e
 WHERE d.expediente_id = e.id
   AND d.requirement_code IN ('recibo-cfe', 'recibo-agua')
   AND d.required = TRUE
   AND (e.property_category_id = '00000000-0000-0000-0026-0000000000c5'
        OR lower(e.property_subtype_name) LIKE 'terreno%');
