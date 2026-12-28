package cn.dongruan.his;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class DongruanApplication {
    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        if (java.util.Arrays.asList(args).contains("--migrate")) {
            if (args.length != 1)
                throw new IllegalArgumentException("迁移模式只接受 --migrate，数据库信息通过环境变量提供");
            SchemaUpgrade.run();
            return;
        }
        SpringApplication.run(DongruanApplication.class, args);
    }
}
