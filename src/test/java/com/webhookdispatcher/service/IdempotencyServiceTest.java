package com.webhookdispatcher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.repository.EventRecordRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private EventRecordRepository eventRecordRepository;

    private IdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        idempotencyService = new IdempotencyService(eventRecordRepository);
    }

    @Test
    void returnsFalseWhenIdempotencyKeyIsUnseen() {
        when(eventRecordRepository.existsByClientIdAndIdempotencyKey("client-a", "key-1"))
                .thenReturn(false);

        assertThat(idempotencyService.isDuplicate("client-a", "key-1")).isFalse();
        verify(eventRecordRepository).existsByClientIdAndIdempotencyKey("client-a", "key-1");
    }

    @Test
    void trimsValuesAndReturnsTrueWhenDuplicateExists() {
        when(eventRecordRepository.existsByClientIdAndIdempotencyKey("client-a", "key-1"))
                .thenReturn(true);

        assertThat(idempotencyService.isDuplicate("  client-a ", "  key-1  ")).isTrue();
        verify(eventRecordRepository).existsByClientIdAndIdempotencyKey("client-a", "key-1");
    }

    @Test
    void findExistingDelegatesToRepositoryWithTrimmedArguments() {
        EventRecord existing = mock(EventRecord.class);
        when(eventRecordRepository.findByClientIdAndIdempotencyKey("client-a", "key-42"))
                .thenReturn(Optional.of(existing));

        Optional<EventRecord> result = idempotencyService.findExisting("client-a", " key-42 ");

        assertThat(result).containsSame(existing);
        verify(eventRecordRepository).findByClientIdAndIdempotencyKey("client-a", "key-42");
    }

    @Test
    void rejectsNullBlankAndOverlongIdentifiers() {
        String tooLongClient = "c".repeat(IdempotencyService.MAX_CLIENT_ID_LENGTH + 1);
        String tooLongKey = "k".repeat(IdempotencyService.MAX_IDEMPOTENCY_KEY_LENGTH + 1);

        assertThatThrownBy(() -> idempotencyService.isDuplicate(null, "key-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> idempotencyService.isDuplicate("  ", "key-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> idempotencyService.isDuplicate(tooLongClient, "key-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> idempotencyService.findExisting("client-a", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> idempotencyService.findExisting("client-a", "   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> idempotencyService.findExisting("client-a", tooLongKey))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
