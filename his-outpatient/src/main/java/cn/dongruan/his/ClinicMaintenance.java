package cn.dongruan.his;

import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Scheduling starts before the database bootstrap runner has committed.
// Keep the job entry points separate so normal requests still use the transactional services.
@Component
class ClinicMaintenance {
    private final ApplicationAvailability availability;
    private final PaymentService payments;
    private final AppointmentService appointments;

    ClinicMaintenance(ApplicationAvailability availability, PaymentService payments, AppointmentService appointments) {
        this.availability = availability;
        this.payments = payments;
        this.appointments = appointments;
    }

    private boolean ready() {
        return availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC;
    }

    @Scheduled(fixedDelay = 15000)
    public void expirePayments() {
        if (ready())
            payments.expire();
    }

    @Scheduled(initialDelay = 15000, fixedDelay = 15000)
    public void releaseExpiredOffers() {
        if (ready())
            appointments.releaseExpiredOffers();
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 60000)
    public void closeUnreported() {
        if (ready())
            appointments.closeUnreported();
    }
}
