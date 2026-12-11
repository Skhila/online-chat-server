package com.chat.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdsTest {

    @Test
    void idsAreVersion7AndTimeOrdered() throws InterruptedException {
        UUID a = Ids.newId();
        Thread.sleep(2);
        UUID b = Ids.newId();
        assertThat(a.version()).isEqualTo(7);
        assertThat(a.compareTo(b)).isNegative();
    }

    @Test
    void tokensAre256BitAndHashIsSha256() {
        String t = SecureTokens.generate();
        assertThat(Base64.getUrlDecoder().decode(t)).hasSize(32);
        assertThat(SecureTokens.sha256(t)).hasSize(32);
        assertThat(SecureTokens.generate()).isNotEqualTo(t);
    }
}
