package com.c21genera.documents.application;

import com.c21genera.documents.DocumentsApi.PageView;
import com.c21genera.documents.domain.DocumentVersion;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.pdf.ProtectedPages;
import com.c21genera.shared.pdf.ProtectedPages.Watermark;
import com.c21genera.shared.storage.FileStorage;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Service;

/**
 * Visor de documentos sin descarga (Control de Cambios #6): el servidor convierte cada página
 * en una imagen con marca de agua (quién consulta y cuándo), así que quien no tiene permiso de
 * descarga nunca recibe el archivo original. No impide una captura de pantalla, pero la marca de
 * agua deja rastro de quién la tomó.
 *
 * <p>Control de Cambios #55: la impresión usa las mismas imágenes, con más resolución y con la
 * marca de quien inició la impresión.
 */
@Service
public class DocumentViewer {

  /** Suficiente para leer una escritura en pantalla sin acercarse demasiado. */
  private static final int SCREEN_DPI = 110;

  /** En papel se lee de cerca: más resolución que en pantalla. */
  private static final int PRINT_DPI = 170;

  private static final int MAX_IMAGE_WIDTH = 1600;
  private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("America/Mexico_City"));

  private final DocumentService documentService;
  private final FileStorage fileStorage;
  private final Clock clock;
  private final ProtectedPages pdfs;

  public record ViewerInfo(int pageCount) {}

  public DocumentViewer(DocumentService documentService, FileStorage fileStorage, Clock clock) {
    this.documentService = documentService;
    this.fileStorage = fileStorage;
    this.clock = clock;
    this.pdfs = new ProtectedPages(fileStorage, clock);
  }

  public ViewerInfo info(UUID versionId) {
    DocumentVersion version = documentService.getVersion(versionId);
    if (version.getStorageKeyPdf() != null) {
      return new ViewerInfo(pdfs.pageCount(version.getStorageKeyPdf()));
    }
    List<PageView> pages = documentService.pagesOf(versionId);
    if (pages.isEmpty()) {
      throw new NotFoundException("El documento todavía no tiene un archivo para consultar.");
    }
    // Sin PDF armado (p. ej. no pasó la calidad): se muestran las imágenes originales; un PDF
    // original que nunca se procesó cuenta sus propias páginas.
    if (pages.size() == 1 && "application/pdf".equals(pages.getFirst().mimeType())) {
      return new ViewerInfo(pdfs.pageCount(pages.getFirst().storageKeyOriginal()));
    }
    return new ViewerInfo(pages.size());
  }

  /** JPEG de la página (1 = la primera) con la marca de agua de quien consulta. */
  public byte[] page(UUID versionId, int pageNumber, String viewerName) {
    String text = (viewerName == null || viewerName.isBlank() ? "Personal C21 Genera" : viewerName) + " · " + WHEN.format(clock.instant());
    return marked(
        versionId, pageNumber, SCREEN_DPI,
        new Watermark("SOLO CONSULTA · " + text, "Consultado por " + text + " · Prohibida su copia o descarga", 0.13f));
  }

  /**
   * JPEG de la página para imprimir. La marca lleva a quien inició la impresión y cuándo la inició:
   * es la misma en todas las páginas aunque tarden en prepararse.
   */
  public byte[] printPage(UUID versionId, int pageNumber, String userIdentity, Instant startedAt) {
    String text = userIdentity + " · " + WHEN.format(startedAt) + " h (Cd. de México)";
    return marked(
        versionId, pageNumber, PRINT_DPI,
        new Watermark(text, "Impresión iniciada por " + text + " · CENTURY 21 Genera · Uso interno", 0.16f));
  }

  private byte[] marked(UUID versionId, int pageNumber, int dpi, Watermark watermark) {
    DocumentVersion version = documentService.getVersion(versionId);
    return ProtectedPages.watermarkedJpeg(() -> render(version, versionId, pageNumber, dpi), watermark);
  }

  private BufferedImage render(DocumentVersion version, UUID versionId, int pageNumber, int dpi) {
    String pdfKey = version.getStorageKeyPdf();
    List<PageView> pages = pdfKey == null ? documentService.pagesOf(versionId) : List.of();
    if (pdfKey == null && pages.size() == 1 && "application/pdf".equals(pages.getFirst().mimeType())) {
      pdfKey = pages.getFirst().storageKeyOriginal();
    }
    if (pdfKey != null) {
      return pdfs.render(pdfKey, pageNumber, dpi);
    }
    PageView page =
        pages.stream().filter(p -> p.pageNumber() == pageNumber).findFirst().orElseThrow(() -> new NotFoundException("La página no existe."));
    try (InputStream in = fileStorage.get(page.storageKeyOriginal())) {
      BufferedImage original = ImageIO.read(in);
      if (original == null) {
        throw new NotFoundException("Esta página no se puede mostrar en el visor.");
      }
      return toRgb(original);
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo mostrar la página", e);
    }
  }

  private static BufferedImage toRgb(BufferedImage source) {
    double scale = source.getWidth() > MAX_IMAGE_WIDTH ? (double) MAX_IMAGE_WIDTH / source.getWidth() : 1.0;
    int width = (int) Math.round(source.getWidth() * scale);
    int height = (int) Math.round(source.getHeight() * scale);
    BufferedImage rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = rgb.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    g.setColor(Color.WHITE);
    g.fillRect(0, 0, width, height);
    g.drawImage(source, 0, 0, width, height, null);
    g.dispose();
    return rgb;
  }
}
