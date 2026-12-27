package com.c21genera.leads.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdvisorNoticePhoneTest {

  @Test
  void usesThe21OnlineNumberOnlyWhenGeneraHasNone() {
    AdvisorProfile p = new AdvisorProfile(UUID.randomUUID());
    assertThat(p.noticePhone()).isNull();
    p.update(true, 5, null, 10L, null);
    p.online21Snapshot(new AdvisorProfile.Online21Snapshot(null, null, null, null, "777 000 0000", null, null, null, Instant.now()));
    assertThat(p.noticePhone()).isEqualTo("+527770000000");
    p.update(true, 5, null, 10L, "+52 777 111 1111");
    assertThat(p.noticePhone()).isEqualTo("+527771111111");
  }
}
