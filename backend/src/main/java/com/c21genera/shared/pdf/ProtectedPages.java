package com.c21genera.shared.pdf;

import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.storage.FileStorage;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Páginas de un PDF como imágenes con marca de agua: quien consulta o imprime nunca recibe el
 * archivo. Lo usan el visor de documentos (Control de Cambios #6), la impresión con marca de agua
 * (#55) y la revisión del contrato antes del visto bueno (#60).
 */
public final class ProtectedPages {

  private static final Duration CACHE_TTL = Duration.ofMinutes(10);
  private static final int CACHE_SIZE = 2;

  /** diagonal: texto repetido en toda la hoja; band: franja inferior con el dato completo. */
  public record Watermark(String diagonal, String band, float opacity) {}

  private final FileStorage fileStorage;
  private final Clock clock;

  /** PDFs recién consultados, en disco: hojear una escritura no la vuelve a descargar por página. */
  private final Map<String, CachedFile> cache = new LinkedHashMap<>();

  private record CachedFile(Path path, Instant openedAt) {}

  public ProtectedPages(FileStorage fileStorage, Clock clock) {
    this.fileStorage = fileStorage;
    this.clock = clock;
  }

  public int pageCount(String pdfStorageKey) {
    return PdfFiles.pageCount(cachedPdf(pdfStorageKey));
  }

  public BufferedImage render(String pdfStorageKey, int pageNumber, int dpi) {
    try (PDDocument document = PdfFiles.open(cachedPdf(pdfStorageKey))) {
      if (pageNumber < 1 || pageNumber > document.getNumberOfPages()) {
        throw new NotFoundException("La página " + pageNumber + " no existe.");
      }
      return PdfFiles.renderPage(PdfFiles.renderer(document), document, pageNumber - 1, dpi);
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo mostrar la página", e);
    }
  }

  /** JPEG de una página con su marca; una a la vez y nunca junto con la IA o el procesamiento de un archivo. */
  public static byte[] watermarkedJpeg(Supplier<BufferedImage> page, Watermark watermark) {
    try {
      return HeavyImageWork.exclusively(
          () -> {
            BufferedImage image = page.get();
            mark(image, watermark);
            return jpeg(image);
          });
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Se interrumpió la consulta del documento", e);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("No se pudo mostrar la página", e);
    }
  }

  private synchronized Path cachedPdf(String storageKey) {
    Instant now = clock.instant();
    for (Iterator<Map.Entry<String, CachedFile>> it = cache.entrySet().iterator(); it.hasNext(); ) {
      Map.Entry<String, CachedFile> entry = it.next();
      if (entry.getValue().openedAt().plus(CACHE_TTL).isBefore(now) || !Files.exists(entry.getValue().path())) {
        deleteQuietly(entry.getValue().path());
        it.remove();
      }
    }
    CachedFile hit = cache.remove(storageKey);
    if (hit != null) {
      cache.put(storageKey, new CachedFile(hit.path(), now));
      return hit.path();
    }
    try {
      Path file = PdfFiles.toTempFile(fileStorage.get(storageKey), ".pdf");
      cache.put(storageKey, new CachedFile(file, now));
      while (cache.size() > CACHE_SIZE) {
        Map.Entry<String, CachedFile> oldest = cache.entrySet().iterator().next();
        deleteQuietly(oldest.getValue().path());
        cache.remove(oldest.getKey());
      }
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo leer el documento", e);
    }
  }

  /** Texto diagonal repetido (tenue, para no tapar el contenido) más una franja inferior legible. */
  private static void mark(BufferedImage image, Watermark watermark) {
    Graphics2D g = image.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    int w = image.getWidth();
    int h = image.getHeight();
    int size = Math.max(14, w / 38);
    g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, size));
    g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, watermark.opacity()));
    g.setColor(new Color(40, 40, 40));
    AffineTransform original = g.getTransform();
    g.rotate(-Math.PI / 6, w / 2.0, h / 2.0);
    int step = size * 6;
    int advance = g.getFontMetrics().stringWidth(watermark.diagonal()) + size * 3;
    for (int y = -h; y < h * 2; y += step) {
      for (int x = -w; x < w * 2; x += advance) {
        g.drawString(watermark.diagonal(), x, y);
      }
    }
    g.setTransform(original);
    g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.8f));
    int band = size + size / 2;
    g.setColor(new Color(255, 255, 255));
    g.fillRect(0, h - band, w, band);
    g.setColor(new Color(60, 60, 60));
    int bandSize = Math.max(11, size * 2 / 3);
    g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, bandSize));
    // Un nombre largo no se corta: la franja completa siempre cabe en la hoja.
    int textWidth = g.getFontMetrics().stringWidth(watermark.band());
    if (textWidth > w - size) {
      g.setFont(g.getFont().deriveFont((float) bandSize * (w - size) / textWidth));
    }
    g.drawString(watermark.band(), size / 2, h - band / 3);
    g.dispose();
  }

  private static byte[] jpeg(BufferedImage image) {
    ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
    try (ByteArrayOutputStream out = new ByteArrayOutputStream(); MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
      ImageWriteParam params = writer.getDefaultWriteParam();
      params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      params.setCompressionQuality(0.8f);
      writer.setOutput(stream);
      writer.write(null, new IIOImage(image, null, null), params);
      stream.flush();
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo preparar la página", e);
    } finally {
      writer.dispose();
    }
  }

  private static void deleteQuietly(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException ignored) {
      // Es un temporal: si no se borra ahora lo limpia el sistema.
    }
  }
}
