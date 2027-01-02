package com.seaman;

import com.seaman.entity.SessionEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.repository.UserRepository;
import com.seaman.service.JwtTokenService;
import com.seaman.service.MessageCodeService;
import com.seaman.service.SessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS, properties = {
        "smart.seaman.datasource.driver=org.h2.Driver",
        "smart.seaman.datasource.url=jdbc:h2:mem:startup;MODE=MySQL",
        "smart.seaman.datasource.username=sa",
        "smart.seaman.datasource.password=",
        "logging.file.path=target/test-logs",
        "fcm.firebase.enabled=false",
        "payment.worker-enabled=false",
        "omise.secret-key=",
        "omise.webhook-secret=",
        "cache.scheduled.notification=-",
        "smart-seaman.security.public-paths.expose-docs=true"
})
@AutoConfigureMockMvc
class SmartSeamanBosApiApplicationTests {

    @MockitoBean
    private SessionService sessions;

    @MockitoBean
    private UserRepository users;

    @MockitoBean
    private MessageCodeService messages;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        for (String name : new String[]{"jwt.secret", "encrypt.cert.key", "object.store.key",
                "object.store.secret", "spring.mail.username", "spring.mail.password"}) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            String value = Base64.getEncoder().encodeToString(bytes);
            registry.add(name, () -> value);
        }
    }

    @Test
    void requiresAuthenticationForRenewals(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/v1/document-renewals")).andExpect(status().isUnauthorized());
    }

    @Test
    void publishesBothRenewalOperationsWhenDocsEnabled(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/smart-seaman-swagger")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/v1/document-renewals'].get").exists())
                .andExpect(jsonPath("$.paths['/v1/document-renewals'].post").exists());
    }

    @Test
    void returnsOnlyOwnersStatusWithSignedToken(@Autowired JwtTokenService jwt, @Autowired MockMvc mvc,
                                                @Autowired NamedParameterJdbcTemplate template) throws Exception {
        var db = template.getJdbcOperations();
        db.execute("CREATE TABLE m_documents (document_code VARCHAR, document_name_th VARCHAR, "
                + "document_name_en VARCHAR, document_status VARCHAR, document_renewal_flag VARCHAR, document_seq INT)");
        db.execute("CREATE TABLE m_document_request (document_code VARCHAR, mobile_user_uuid VARCHAR, document_status_id INT)");
        db.execute("CREATE TABLE m_document_status (id INT, document_status_code VARCHAR, "
                + "document_mobile_status_code VARCHAR, name_th VARCHAR, name_en VARCHAR)");
        db.execute("INSERT INTO m_documents VALUES ('DOC001','เอกสาร','Document','A','Y',1),"
                + "('DOC002','ใบรับรอง','Certificate','A','YES',2)");
        db.execute("INSERT INTO m_document_status VALUES (1,'REVIEW','DOCUMENT_REVIEW','ตรวจ','Review'),"
                + "(2,'DELIVERING','DELIVERING','จัดส่ง','Delivering')");
        db.execute("INSERT INTO m_document_request VALUES ('DOC001','owner',1),"
                + "('DOC001','other',2),('DOC002','other',2)");

        SessionEntity session = new SessionEntity();
        session.setClientSessionId("session-1");
        session.setUserId("user-1");
        session.setIsOnline("YES");
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(sessions.findById("session-1")).thenReturn(session);
        when(users.findByUserUID("user-1")).thenReturn(user);
        when(messages.getMessageDescription("MA00000", "EN")).thenReturn("Success");

        String bearer = jwt.generateToken(Map.of("jti", "session-1"), "mobile");
        mvc.perform(get("/v1/document-renewals")
                        .header("Authorization", "Bearer " + bearer)
                        .header("Accept-Language", "EN")
                        .header("devicemodel", "mobile")
                        .header("correlationid", "test-request"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("MA00000"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].documentMobileStatusCode").value("DOCUMENT_REVIEW"))
                .andExpect(jsonPath("$.data[1].documentName").value("Certificate"))
                .andExpect(jsonPath("$.data[1].documentMobileStatusCode").doesNotExist());
    }
}
