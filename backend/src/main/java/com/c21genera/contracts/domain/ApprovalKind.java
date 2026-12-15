package com.c21genera.contracts.domain;

/** Control de Cambios #60: los dos vistos buenos, independientes entre sí. */
public enum ApprovalKind {
  DOCUMENTS("documentos"),
  CONTRACT("contrato");

  private final String label;

  ApprovalKind(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
