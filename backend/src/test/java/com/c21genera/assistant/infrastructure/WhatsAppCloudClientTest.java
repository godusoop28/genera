package com.c21genera.assistant.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WhatsAppCloudClientTest {

  @Test
  void alternativeFormatOnlyForMexicanMobiles() {
    assertThat(WhatsAppCloudClient.withoutMobileOne("5215500000000")).isEqualTo("525500000000");
    assertThat(WhatsAppCloudClient.withoutMobileOne("525500000000")).isNull();
    assertThat(WhatsAppCloudClient.withoutMobileOne("15550000000")).isNull();
    assertThat(WhatsAppCloudClient.withoutMobileOne(null)).isNull();
  }
}
