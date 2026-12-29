package cn.dongruan.his.common;

import java.time.*;
import java.util.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

public final class Domain {
    private Domain() {}

    public enum Role { ADMIN, MANAGER, REG, DOCTOR, NURSE, CHECK, LAB, TREAT, PHARMACY, PATIENT }

    public record Actor(Role role, String name, Long patientId, String account, Integer doctorId, String unit,
                        Long ownerId, @JsonIgnore int revision) implements java.io.Serializable {
        public Actor(Role role, String name, Long patientId) {
            this(role, name, patientId, role.name(), null, "", patientId, 1);
        }
        public String signature() {
            return role == Role.PATIENT ? "就诊卡 " + ownerId : name + " · " + account;
        }
        public void checkVisit(Visit visit) {
            checkPatient(visit.patientId);
            if (role == Role.DOCTOR && !Objects.equals(doctorId, visit.doctorId))
                throw new Fault(403, "该就诊未分配给本人");
        }
        public boolean may(Role... roles) {
            return role == Role.ADMIN || List.of(roles).contains(role);
        }
        public void require(Role... roles) {
            if (!may(roles))
                throw new Fault(403, "当前岗位无此操作权限");
        }
        public void checkPatient(long id) {
            if (role == Role.PATIENT && !Objects.equals(patientId, id))
                throw new Fault(403, "只能查看本人的就诊信息");
        }
    }

    public static class Fault extends RuntimeException {
        public final int status;
        public Fault(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }

    public static void check(boolean valid, String error) {
        if (!valid)
            throw new Fault(409, error);
    }

    public static <T> T found(T value) {
        if (value == null)
            throw new Fault(404, "记录不存在，请刷新列表");
        return value;
    }

    public static String clean(String value, int length, String field) {
        String s = value == null ? "" : value.strip();
        if (s.length() > length)
            throw new Fault(400, field + "最多 " + length + " 字");
        return s;
    }

    public static String required(String value, int length, String field) {
        String s = clean(value, length, field);
        if (s.isBlank())
            throw new Fault(400, "请填写" + field);
        return s;
    }

    public static class Patient {
        public long id;
        public String realName, gender;
        public int age;
        @JsonIgnore public String pinDigest;
        public LocalDateTime createdAt;
    }

    public record PreviousVisit(long id, LocalDate visitDay, String department, String doctor,
            String complaint, String diagnosis, String advice, String history, String allergy,
            String reportedComplaint, String intakeSource) {}
    public record Doctor(int id, String name, String title, String department, String room, int fee,
            int quota, int booked, Integer morningQuota, int morningBooked, int scheduleRevision) {}
    public record ServiceItem(int id, String name, String kind, int price, String destination) {}

    public record Schedule(int id, LocalDate day, Integer quota, Integer morningQuota, Integer previousRevision) {}

    public record ReturnLine(String state, int number, int revision, int position, LocalDateTime calledAt) {}
    public static class Visit {
        public long id, patientId;
        public String realName, gender;
        public int age, doctorId, queueNo;
        public LocalDate visitDay;
        public String visitState, slotCode, channelName;
        public LocalDateTime checkedInAt;
        public int queueRank, skippedCount, registrationFee, bookingRevision;
        public String arrivalStatus;
        public Integer substituteId;
        @JsonIgnore public Integer walkInMorning;
        public Integer ahead, estimatedMinutes, sampleIntervals;
        public ReturnLine returnLine;
        public Boolean canReturn;
        public LocalDateTime arrivedAt, calledAt, startedAt, endedAt, updatedAt;
    }

    public static class Item {
        public long id, registerId;
        public int itemId, quantity, unitPrice;
        public String kind, itemName, instruction, orderState, report;
        public ClinicalDocument document;
        public String rxStage, resolution;
        public Long replacesId, replacedById;
        public ClinicalProgress progress;
        public Boolean refundable;
        public LocalDateTime createdAt, updatedAt;
        public int amount() {
            return quantity * unitPrice;
        }
    }

    // Safe for the assigned doctor and the current patient. Work in review has no attached image.
    public record ClinicalProgress(String stage, int revision, LocalDateTime appointmentAt, String barcode,
            String sampleType, String imageCode, String reviewer, LocalDateTime startedAt,
            LocalDateTime recordedAt, LocalDateTime updatedAt, boolean refundable,
            String deviceCode, String deviceName, String roomName, String briefing,
            LocalDateTime endsAt, LocalDateTime checkedAt, LocalDateTime calledAt) {}

    public record ChartFields(String pastHistory, String personalHistory, String familyHistory,
            String exam, String auxiliary, String preliminary, String diagnosisCode) {
        public ChartFields normalized(boolean formal) {
            String code = clean(diagnosisCode, 16, "诊断编码").toUpperCase(Locale.ROOT);
            if (formal && !code.isBlank() && !code.matches("[A-Z][0-9]{2}(?:[.][A-Z0-9]{1,9})?"))
                throw new Fault(400, "请核对 ICD-10 编码格式，也可以暂时留空");
            return new ChartFields(clean(pastHistory, 500, "既往史"), clean(personalHistory, 500, "个人史"),
                    clean(familyHistory, 500, "家族史"), clean(exam, 800, "体格检查"),
                    clean(auxiliary, 800, "辅助检查"), clean(preliminary, 500, "初步判断"), code);
        }
    }
    public record Note(long registerId, String complaint, String history, String allergy, String diagnosis,
            String advice, int revision, LocalDateTime updatedAt, LocalDateTime confirmedAt, ChartFields details) {}
    public record Receipt(long id, long registerId, long orderId, int amount, String method, String actor,
            LocalDateTime createdAt, String tradeNo, String payChannel, String gatewayNo, String originalNo,
            String realName, String itemName, String bundleNo, String sourceActor) {}
    public record Entry(long id, Long registerId, String actor, String activity, LocalDateTime createdAt) {}

    public record Day(LocalDate visitDay, long visits, long completed, long waiting) {}

    public record Tally(LocalDate payDay, long total) {}

    public record Call(
            int queueNo, String visitState, String department, String room, LocalDateTime calledAt) {}
    public record Registration(
            String realName, String gender, Integer age, int doctorId, LocalDate day, String requestKey,
            Long cardId, String slot, Integer expectedFee, String expectedDoctor, String expectedDepartment, Long waitId,
            @JsonProperty(access=JsonProperty.Access.WRITE_ONLY) String idNumber) {
        public Registration withoutNumber() {
            return new Registration(realName, gender, age, doctorId, day, requestKey, cardId, slot, expectedFee,
                    expectedDoctor, expectedDepartment, waitId, null);
        }
        @Override public String toString() { return "Registration[redacted]"; }
    }
    public record Usage(String route, String dose, String frequency, int days) {}
    public record Reading(String name, String value, String unit, String low, String high, String flag) {}
    public record ClinicalDocument(Usage usage, List<Reading> readings, String author, String decision, String reason, String reviewedBy) {}

    public record NewOrder(String kind, int itemId, int quantity, String instruction, String requestKey, Usage usage,
            Long replacesId, Integer noteRevision, boolean reviewed, boolean duplicateReviewed, Integer expectedPriceFen) {}

    public record Change(String action, String text, Integer revision, List<Reading> readings) {}

    public record StockChange(int delta, String reason, String requestKey, String batchCode, LocalDate expirationDate) {}

    public record Login(String account, String password) {
        @Override public String toString() { return "Login[redacted]"; }
    }

    public record Question(String question, boolean useModel, boolean healthConsent) {
        @Override public String toString() { return "Question[redacted]"; }
    }
}
