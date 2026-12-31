package cn.dongruan.his;

import cn.dongruan.his.common.RestBean;
import cn.dongruan.his.common.Domain.Fault;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class Errors extends ResponseEntityExceptionHandler {
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = switch (status.value()) {
            case 400 -> "请检查日期、数字或请求格式";
            case 404 -> "未找到对应资源";
            case 405 -> "请求方法不支持";
            case 415 -> "请使用 JSON 格式";
            default -> "请求暂时无法处理";
        };
        return ResponseEntity.status(status)
                .headers(headers)
                .body(new RestBean<>(null, 0, message, status.value()));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<RestBean<Void>> unavailable(DataAccessException error) {
        // SQL may contain clinical data. Do not include it in server messages.
        logger.error("Data access failure: " + error.getClass().getSimpleName());
        return fault(new Fault(503, "暂时无法读写数据，请刷新并核对操作结果"));
    }

    @ExceptionHandler(Fault.class)
    ResponseEntity<RestBean<Void>> fault(Fault f) {
        var response = ResponseEntity.status(f.status);
        if (f instanceof Access.RetryLater retry)
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(retry.seconds));
        return response.body(new RestBean<>(null, 0, f.getMessage(), f.status));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<RestBean<Void>> duplicate() {
        return fault(new Fault(409, "请求已处理或数据已更新，请刷新后核对"));
    }
}
