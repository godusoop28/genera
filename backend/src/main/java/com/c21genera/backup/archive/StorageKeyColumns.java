package com.c21genera.backup.archive;

import java.util.Set;

/**
 * Qué columnas apuntan a archivos del almacenamiento. Se reconocen por nombre para que una tabla
 * nueva entre sola al respaldo; StorageKeyColumnsTest falla si aparece una columna "*_key" sin clasificar.
 */
final class StorageKeyColumns {

  private static final Set<String> NAMED =
      Set.of("signed_package_key", "signature_image_key", "evidence_key", "privacy_notice_key", "draft_pdf_key", "signed_pdf_key");
  /** Columnas con un arreglo JSON de claves. */
  private static final Set<String> LISTS = Set.of("photo_keys");
  /** Llaves de negocio que no son archivos. */
  static final Set<String> NOT_FILES =
      Set.of("property_key", "contact_key", "dedupe_key", "external_key", "form_key", "owner_key", "prompt_key", "request_key", "setting_key");

  private StorageKeyColumns() {}

  static boolean isFile(String column) {
    return column.contains("storage_key") || NAMED.contains(column) || isList(column);
  }

  static boolean isList(String column) {
    return LISTS.contains(column);
  }
}
