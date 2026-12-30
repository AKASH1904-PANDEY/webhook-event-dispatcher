package com.webhookdispatcher.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffCalculatorTest {

    @Test
    void computesExponentialSequenceAndCapsAtMaxBackoff() {
        BackoffCalculator calculator = new BackoffCalculator(
                Duration.ofSeconds(5),
                2.0,
                Duration.ofSeconds(30)
        );

        assertThat(calculator.delayForAttempt(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(calculator.delayForAttempt(2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(calculator.delayForAttempt(3)).isEqualTo(Duration.ofSeconds(20));
        assertThat(calculator.delayForAttempt(4)).isEqualTo(Duration.ofSeconds(30));
        assertThat(calculator.delayForAttempt(10)).isEqualTo(Duration.ofSeconds(30));
        assertThat(calculator.delayForAttempt(1000)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void rejectsInvalidConfigurationAndAttemptNumbers() {
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ZERO, 2.0, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ofSeconds(5), 0.5, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ofSeconds(10), 2.0, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class);

        BackoffCalculator calculator = new BackoffCalculator(
                Duration.ofSeconds(1), 2.0, Duration.ofSeconds(10)
        );
        assertThatThrownBy(() -> calculator.delayForAttempt(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.delayForAttempt(-3))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
