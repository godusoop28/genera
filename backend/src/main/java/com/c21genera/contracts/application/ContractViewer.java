package com.c21genera.contracts.application;

import com.c21genera.contracts.domain.ContractGeneration;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.pdf.ProtectedPages;
import com.c21genera.shared.pdf.ProtectedPages.Watermark;
import com.c21genera.shared.storage.FileStorage;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Service;

/**
 * Control de Cambios #60: quien da el visto bueno (y el asesor que corrige) lee el contrato en el
 * visor, sin descargarlo. Mientras falte un visto bueno, cada página dice que no está listo para firma.
 */
@Service
public class ContractViewer {

  private static final int DPI = 110;
  private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("America/Mexico_City"));

  private final ProtectedPages pages;
  private final Clock clock;

  public ContractViewer(FileStorage fileStorage, Clock clock) {
    this.pages = new ProtectedPages(fileStorage, clock);
    this.clock = clock;
  }

  public int pageCount(ContractGeneration contract) {
    return pages.pageCount(pdfOf(contract));
  }

  public byte[] page(ContractGeneration contract, int pageNumber, String viewerName, boolean cleared) {
    String key = pdfOf(contract);
    String text = (cleared ? "SOLO CONSULTA" : "EN REVISIÓN · NO LISTO PARA FIRMA") + " · " + viewerName + " · " + WHEN.format(clock.instant());
    return ProtectedPages.watermarkedJpeg(
        () -> pages.render(key, pageNumber, DPI), new Watermark(text, "Contrato versión " + contract.getVersionNumber() + " · " + text, 0.13f));
  }

  private static String pdfOf(ContractGeneration contract) {
    String key = contract.getSignedPackageKey() != null ? contract.getSignedPackageKey() : contract.getPdfStorageKey();
    if (key == null) {
      throw new NotFoundException("Esta versión del contrato no tiene un PDF para consultar.");
    }
    return key;
  }
}
