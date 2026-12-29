package com.webhookdispatcher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SignatureServiceTest {

    private SignatureService signatureService;

    @BeforeEach
    void setUp() {
        signatureService = new SignatureService();
    }

    @Test
    void signsKnownRfc4231TestVector() {
        String signature = signatureService.sign("what do ya want for nothing?", "Jefe");

        assertThat(signature)
                .isEqualTo("sha256=5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
    }

    @Test
    void generatesDistinctSignaturesForDifferentPayloadsOrSecrets() {
        String base = signatureService.sign("{\"orderId\":1}", "secret-a");
        String diffPayload = signatureService.sign("{\"orderId\":2}", "secret-a");
        String diffSecret = signatureService.sign("{\"orderId\":1}", "secret-b");

        assertThat(base).startsWith("sha256=").hasSize(71);
        assertThat(base).isNotEqualTo(diffPayload);
        assertThat(base).isNotEqualTo(diffSecret);
    }

    @Test
    void handlesEmptyAndUtf8Payloads() {
        String emptySig = signatureService.sign("", "my-secret");
        String utf8Sig = signatureService.sign("{\"note\":\"café 🚀\"}", "my-secret");

        assertThat(signatureService.verify("", "my-secret", emptySig)).isTrue();
        assertThat(signatureService.verify("{\"note\":\"café 🚀\"}", "my-secret", utf8Sig)).isTrue();
    }

    @Test
    void verifiesMatchingSignatureAndRejectsTamperedOrMalformedValues() {
        String payload = "{\"event\":\"order.created\",\"amount\":4200}";
        String secret = "whsec_test_secret";
        String valid = signatureService.sign(payload, secret);

        assertThat(signatureService.verify(payload, secret, valid)).isTrue();
        assertThat(signatureService.verify(payload, secret, "  " + valid + "  ")).isTrue();

        assertThat(signatureService.verify(payload + " ", secret, valid)).isFalse();
        assertThat(signatureService.verify(payload, "wrong-secret", valid)).isFalse();
        assertThat(signatureService.verify(payload, secret, valid.substring(7))).isFalse();
        assertThat(signatureService.verify(payload, secret, "sha256=deadbeef")).isFalse();
        assertThat(signatureService.verify(payload, secret, null)).isFalse();
        assertThat(signatureService.verify(payload, secret, "   ")).isFalse();
        assertThat(signatureService.verify(null, secret, valid)).isFalse();
        assertThat(signatureService.verify(payload, " ", valid)).isFalse();
    }

    @Test
    void throwsOnNullPayloadOrBlankSecretWhenSigning() {
        assertThatThrownBy(() -> signatureService.sign(null, "secret"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signatureService.sign("{}", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signatureService.sign("{}", "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
