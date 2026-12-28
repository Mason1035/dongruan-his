package cn.dongruan.his;

import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;

import static org.mockito.Mockito.*;

class ClinicMaintenanceTest {
    @Test
    void waitsForDatabaseBootstrapAndPausesAgainWhenShuttingDown() {
        var availability = mock(ApplicationAvailability.class);
        var payments = mock(PaymentService.class);
        var appointments = mock(AppointmentService.class);
        var jobs = new ClinicMaintenance(availability, payments, appointments);
        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        tick(jobs);
        verifyNoInteractions(payments, appointments);

        when(availability.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        tick(jobs);
        verify(payments).expire();
        verify(appointments).releaseExpiredOffers();
        verify(appointments).closeUnreported();

        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        tick(jobs);
        verifyNoMoreInteractions(payments, appointments);
    }

    private static void tick(ClinicMaintenance jobs) {
        jobs.expirePayments();
        jobs.releaseExpiredOffers();
        jobs.closeUnreported();
    }
}
