package com.seaman.controller.advice;

import com.seaman.constant.AppStatus;
import com.seaman.model.response.ExceptionResponse;
import com.seaman.service.MessageCodeService;
import com.seaman.service.TransactionLogsService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExceptionAdviceTest {
    @Test
    void unexpectedDatabaseExceptionReturnsSafeHttp500() {
        MessageCodeService messages = mock(MessageCodeService.class);
        TransactionLogsService logs = mock(TransactionLogsService.class);
        ExceptionAdvice advice = new ExceptionAdvice(messages, new MockHttpServletRequest(), logs);
        BadSqlGrammarException failure = new BadSqlGrammarException("payment lookup", "SELECT private_column",
                new SQLException("Unknown column private_column"));

        ResponseEntity<Object> response = advice.handleException(failure);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        ExceptionResponse body = (ExceptionResponse) response.getBody();
        assertNotNull(body);
        assertEquals(AppStatus.EXCEPTION_TECHNICAL, body.getCode());
        assertEquals("Technical exception", body.getDescription());
        assertNull(body.getData());
        verifyNoInteractions(messages);
    }
}
