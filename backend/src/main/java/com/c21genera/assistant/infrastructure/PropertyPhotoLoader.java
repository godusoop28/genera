package com.c21genera.assistant.infrastructure;

import com.c21genera.shared.pdf.HeavyImageWork;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Descarga la foto de una propiedad y la deja en JPG: 21Online las entrega en WebP y WhatsApp no lo acepta. */
@Component
class PropertyPhotoLoader {

  private static final Logger log = LoggerFactory.getLogger(PropertyPhotoLoader.class);
  private static final int MAX_BYTES = 10 * 1024 * 1024;
  private static final int MAX_SIDE = 1280;

  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();

  /** null si no se pudo descargar o leer. */
  byte[] jpeg(String url) {
    if (url == null || !url.startsWith("https://")) {
      return null;
    }
    try {
      HttpResponse<InputStream> response =
          http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
      byte[] body;
      try (InputStream in = response.body()) {
        body = response.statusCode() == 200 ? in.readNBytes(MAX_BYTES + 1) : new byte[0];
      }
      if (body.length == 0 || body.length > MAX_BYTES) {
        log.warn("Foto de propiedad no disponible (estado {}, {} bytes)", response.statusCode(), body.length);
        return null;
      }
      return HeavyImageWork.exclusively(() -> toJpeg(body));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (Exception e) {
      log.warn("No se pudo preparar la foto de una propiedad ({})", e.getClass().getSimpleName());
      return null;
    }
  }

  static byte[] toJpeg(byte[] body) throws IOException {
    BufferedImage image;
    try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(body))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return null;
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(input);
        ImageReadParam param = reader.getDefaultReadParam();
        // Las fotos muy grandes se leen ya reducidas para no ocupar memoria de más.
        int step = Math.max(1, Math.max(reader.getWidth(0), reader.getHeight(0)) / (MAX_SIDE * 2));
        param.setSourceSubsampling(step, step, 0, 0);
        image = reader.read(0, param);
      } finally {
        reader.dispose();
      }
    }
    double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(image.getWidth(), image.getHeight()));
    int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
    int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
    BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = rgb.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    g.drawImage(image, 0, 0, w, h, Color.WHITE, null);
    g.dispose();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    return ImageIO.write(rgb, "jpg", out) ? out.toByteArray() : null;
  }
}
