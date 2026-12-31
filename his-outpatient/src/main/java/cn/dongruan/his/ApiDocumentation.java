package cn.dongruan.his;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.*;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
class ApiDocumentation {
    @Bean
    OpenAPI clinicalApi() {
        return new OpenAPI().info(new Info()
                        .title("东软云医疗 · 门诊接口")
                        .version("4.1.0")
                        .description("教学数据和模拟支付。返回结构为 "
                                     + "list、totalCount、msg、status。浏览器登录时带入口，随后以同一标签页的"
                                     + "选择器和配套 HttpOnly Cookie "
                                     + "共同认证。服务客户端登录及后续调用省略入口，使用独立 X-Session。"));
    }

    @Bean
    OpenApiCustomizer portalRules() {
        Set<String> open = Set.of("/api/hello", "/api/login", "/api/account/register",
                "/api/account/phone/reset-password", "/api/account/sample-card-code",
                "/api/appointments/week", "/api/screen", "/api/screen/events");
        return api -> {
            api.getPaths().remove("/api/demo/{role}");
            api.getPaths().remove("/api/visits");
            api.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> {
                boolean guest = open.contains(path) || path.startsWith("/api/simulator/");
                String area = path.startsWith("/api/admin/")                     ? "运营与系统管理"
                        : path.startsWith("/api/nursing")                        ? "门诊分诊与回诊"
                        : path.startsWith("/api/clinical/")                      ? "病历与医技交接"
                        : path.startsWith("/api/patient/")                       ? "患者服务"
                        : path.startsWith("/api/bulletins")                      ? "院内公告"
                        : path.startsWith("/api/appointments/")                  ? "号源与报到"
                        : path.startsWith("/api/account/")                       ? "患者与账号"
                        : path.startsWith("/api/screen")                         ? "候诊公示"
                        : path.contains("payment") || path.contains("simulator") ? "模拟支付"
                        : path.startsWith("/api/stock") || path.startsWith("/api/drugs")
                                || path.endsWith("/movements")
                        ? "药库"
                        : "门诊服务";
                op.setTags(List.of(area));
                if (path.equals("/api/login"))
                    op.setDescription("患者可用就诊卡号、建卡时登记的身份证号或已绑定手机号和原密码登录。验证码不能登录。医护与管理入口沿用工号。");
                if (path.equals("/api/account/window-code"))
                    op.setDescription("当面核验后签发一次性核验码。挂号员只能办理建卡，管理员还可办理绑号与密码重置。");
                if (path.equals("/api/account/sample-card-code"))
                    op.setDescription("教学患者端提交自填姓名、证件号、年龄、性别及手机号，仅返回一次性模拟建卡码与有效秒数。请只用模拟资料。");
                if (path.equals("/api/account/register"))
                    op.setDescription("使用窗口核验码建卡，或在教学环境传入 simulated=true 和匹配自填资料的模拟建卡码。模拟码不能用于登录、换绑或重置密码。");
                if (path.equals("/api/account/phone/reset-password"))
                    op.setDescription("凭已绑定的模拟手机号和窗口签发的重置核验码设置新密码。不会自动登录。");
                boolean patientOnly = path.startsWith("/api/account/phone") || path.equals("/api/account/sample-card-code");
                if (!guest || patientOnly || path.equals("/api/login") || path.equals("/api/appointments/week")) {
                    var entry = new StringSchema();
                    entry.setEnum(patientOnly ? List.of("patient") : List.of("patient", "workbench", "admin"));
                    op.addParametersItem(new Parameter()
                                    .name("X-Portal")
                                    .in("header")
                                    .schema(entry)
                                    .required(patientOnly)
                                    .description(patientOnly ? "仅对教学环境患者入口开放，验证码不可用于登录"
                                                       : "浏览器入口与工号必须匹配，医护为 workbench"));
                    if (!guest || path.equals("/api/appointments/week")) {
                        op.addParametersItem(new Parameter()
                                        .name("X-Session")
                                        .in("header")
                                        .schema(new StringSchema())
                                        .required(!guest)
                                        .description("会话选择器或客户端令牌。带 move "
                                                     + "查询号源时也需要验证预约归属。"));
                        op.getResponses().addApiResponse("401", new ApiResponse().description("请重新登录"));
                        op.getResponses().addApiResponse(
                                "403", new ApiResponse().description("岗位或数据范围不允许"));
                    }
                }
                op.getResponses().addApiResponse(
                        "409", new ApiResponse().description("状态或版本已变化，请刷新后重试"));
            }));
        };
    }
}
