package stayready.shared.security.interfaces

import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MissingRequestValueException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.resource.NoResourceFoundException
import stayready.shared.security.application.ApiFailure

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ApiFailure::class)
    fun failure(error: ApiFailure) = ResponseEntity.status(error.status).body(mapOf("code" to error.code, "message" to error.message))

    @ExceptionHandler(NoResourceFoundException::class)
    fun missing() = failure(ApiFailure.missing())

    @ExceptionHandler(
        HttpMessageNotReadableException::class,
        MissingRequestValueException::class,
        MethodArgumentTypeMismatchException::class,
    )
    fun invalid() = failure(ApiFailure(400, "invalid-parameter", "요청 형식이나 값이 올바르지 않습니다."))
}
