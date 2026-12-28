package cn.dongruan.his;

import java.sql.DriverManager;
import java.util.HashSet;
import java.util.Set;
import org.flywaydb.core.Flyway;

/** Explicit offline upgrade of this project's MySQL 2.0 schema. Never started by the web profile. */
final class SchemaUpgrade {
    private SchemaUpgrade() {}

    static void run() throws Exception {
        String user = required("HIS_MIGRATION_USER"), password = required("HIS_MIGRATION_PASSWORD");
        String db = required("HIS_DB_NAME");
        String host = System.getenv().getOrDefault("HIS_DB_HOST", "127.0.0.1");
        String port = System.getenv().getOrDefault("HIS_DB_PORT", "3306");
        if (!db.matches("[A-Za-z0-9_]{1,64}") || !host.matches("[a-zA-Z0-9.\\-]+")
                || !port.matches("[0-9]{1,5}") || Integer.parseInt(port) > 65535
                || Integer.parseInt(port) == 0)
            throw new IllegalArgumentException("请检查目标数据库地址、端口及库名");
        String url = "jdbc:mysql://" + host + ":" + port + "/" + db
                + "?characterEncoding=UTF-8&connectionTimeZone=Asia/Shanghai&allowMultiQueries=false";
        try (var conn = DriverManager.getConnection(url, user, password); var stmt = conn.createStatement()) {
            Set<String> tables = new HashSet<>();
            try (var rs = stmt.executeQuery("SELECT table_name FROM information_schema.tables WHERE "
                                            + "table_schema=DATABASE() AND table_type='BASE TABLE'")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            if (!tables.containsAll(Set.of("department", "employee", "scheduling", "patient", "register",
                        "work_lock", "medical_record", "medical_technology", "drug_info", "drug_inventory",
                        "drug_transaction", "care_order", "expense_records", "submission", "audit_event",
                        "staff_account", "card_security", "identity_event", "family_grant", "hospital_setting",
                        "message_read", "visit_booking", "payment_bundle", "order_document", "service_guide")))
                throw new IllegalStateException(
                        "仅支持已核对的东软云医疗 2.0 及后续业务库。空库请先按部署指南初始化。");
            try (var rs = stmt.executeQuery(
                         "SELECT COUNT(*) FROM expense_records WHERE pay_state='PENDING'")) {
                if (rs.next() && rs.getLong(1) > 0)
                    throw new IllegalStateException("存在待付款单，请在旧版收银台完成或取消后再停机升级。");
            }
        }
        var flyway = Flyway.configure()
                             .dataSource(url, user, password)
                             .locations("classpath:db/migration")
                             .cleanDisabled(true)
                             .baselineOnMigrate(true)
                             .baselineVersion("2.0")
                             .validateMigrationNaming(true)
                             .load();
        var result = flyway.migrate();
        flyway.validate();
        System.out.println("数据库版本 " + flyway.info().current().getVersion() + "，本次执行迁移数 "
                + result.migrationsExecuted);
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank())
            throw new IllegalStateException("缺少环境变量 " + name);
        return value;
    }
}
