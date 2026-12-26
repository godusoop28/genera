package com.c21genera.assistant.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** WhatsApp solo acepta JPG o PNG y 21Online entrega WebP. */
class PropertyPhotoLoaderTest {

  private static final String WEBP = "UklGRkgAAABXRUJQVlA4IDwAAACQAwCdASooABgAPm02l0gkIyIhJWgAgA2JZwDNdoB+AABB4PG4AJv/+LORiOzzf/wPy6cKRGugvoAAAAA=";

  @Test
  void convertsWebpToJpeg() throws Exception {
    byte[] jpeg = PropertyPhotoLoader.toJpeg(Base64.getDecoder().decode(WEBP));
    assertThat(jpeg[0] & 0xFF).isEqualTo(0xFF);
    assertThat(jpeg[1] & 0xFF).isEqualTo(0xD8);
    assertThat(ImageIO.read(new ByteArrayInputStream(jpeg)).getWidth()).isEqualTo(40);
  }

  @Test
  void shrinksLargeTransparentPhotos() throws Exception {
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(4000, 2000, BufferedImage.TYPE_INT_ARGB), "png", png);
    BufferedImage out = ImageIO.read(new ByteArrayInputStream(PropertyPhotoLoader.toJpeg(png.toByteArray())));
    assertThat(out.getWidth()).isEqualTo(1280);
    assertThat(out.getHeight()).isEqualTo(640);
  }
}
