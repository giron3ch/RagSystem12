package com.ragsystem12.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> business(ApiException error) { return response(error.status(), error.getMessage()); }

    @ExceptionHandler(BindException.class)
    ResponseEntity<?> validation(BindException error) {
        var field = error.getBindingResult().getFieldError();
        return response(400, field == null ? "请检查输入内容" : field.getField() + " " + field.getDefaultMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class,
            jakarta.validation.ConstraintViolationException.class,
            org.springframework.web.method.annotation.HandlerMethodValidationException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    ResponseEntity<?> malformed(Exception error) { return response(400, "请求格式或参数有误"); }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> duplicate(Exception error) { return response(409, "名称重复或记录仍被其他数据引用"); }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<?> denied(Exception error) { return response(403, "无权执行此操作"); }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<?> upload(Exception error) { return response(413, "文件大小超过 50 MB"); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception error) {
        log.error("Request failed: {}", error.getClass().getSimpleName());
        return response(500, "操作失败，请稍后重试");
    }

    private ResponseEntity<?> response(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("code", status, "message", message));
    }
}
