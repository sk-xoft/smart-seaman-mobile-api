package com.seaman.service;

import com.seaman.constant.AppSys;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.DocumentRenewalTransactionEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.model.response.DocumentRenewalTimelineResponse;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentRenewalTimelineServiceTest {
    @Mock DocumentRenewalFoundationRepository repository;
    @Mock HttpServletRequest request;
    @Mock ThailandPostTrackingService trackingService;

    private DocumentRenewalTimelineService service;

    @BeforeEach
    void setUp() {
        service = new DocumentRenewalTimelineService(repository, request, trackingService);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("user-uuid");
        lenient().when(request.getAttribute("userObject")).thenReturn(user);
        lenient().when(request.getAttribute(AppSys.LANGUAGE)).thenReturn("TH");
    }

    @Test
    void documentReviewReturnsLatestMobileNoteAndScopedFiles() throws Exception {
        DocumentRenewalRequestEntity owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id");
        owned.setRequestNo("260700001");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        com.seaman.model.response.DocumentRenewalTimelineStatusResponse.Timeline timeline =
                new com.seaman.model.response.DocumentRenewalTimelineStatusResponse.Timeline();
        timeline.setDateTime("2026-10-31T10:30:00Z");
        timeline.setNote("Documents received");
        when(repository.latestTimelineStatus("request-id", "user-uuid", "DOCUMENT_REVIEW")).thenReturn(timeline);
        com.seaman.model.response.DocumentRequestItemResponse profile = new com.seaman.model.response.DocumentRequestItemResponse();
        profile.setApproveStatus("PASS");
        profile.setStorageScope("PROFILE");
        profile.setDocumentMasterRequestItemCode("MRI001");
        com.seaman.model.response.DocumentRequestItemResponse support = new com.seaman.model.response.DocumentRequestItemResponse();
        support.setApproveStatus("PASS");
        support.setStorageScope("REQUEST");
        support.setDocumentMasterRequestItemCode("MRI002");
        com.seaman.model.response.DocumentRequestItemFileResponse front = new com.seaman.model.response.DocumentRequestItemFileResponse();
        front.setDocumentType("ID_CARD"); front.setSlotCode("FRONT");
        com.seaman.model.response.DocumentRequestItemFileResponse document = new com.seaman.model.response.DocumentRequestItemFileResponse();
        document.setDocumentType("GENERAL"); document.setSlotCode("MAIN"); document.setFilePath("sea-service.pdf");
        when(repository.findTimelineItems("request-id", "user-uuid")).thenReturn(java.util.Arrays.asList(profile, support));
        when(repository.findTimelineFiles("request-id", "user-uuid", Collections.singletonList("MRI001"), false))
                .thenReturn(Collections.singletonMap("MRI001", Collections.singletonList(front)));
        when(repository.findTimelineFiles("request-id", "user-uuid", Collections.singletonList("MRI002"), true))
                .thenReturn(Collections.singletonMap("MRI002", Collections.singletonList(document)));
        com.seaman.model.response.DocumentRenewalTimelineStatusResponse response = service.timelineStatus(" 260700001 ", " document_review ");
        assertEquals("DOCUMENT_REVIEW", response.getDocumentMobileStatusCode());
        assertEquals("Documents received", response.getTimeline().getNote());
        assertEquals("INCOMPLETE", response.getItems().get(0).getDocumentStatus());
        assertEquals("COMPLETE", response.getItems().get(1).getDocumentStatus());
        assertEquals("sea-service.pdf", response.getItems().get(1).getFilePath());
        assertEquals(1, response.getItems().get(1).getFileUploaded());
        com.fasterxml.jackson.databind.JsonNode json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(response);
        assertEquals("2026-10-31T10:30:00Z", json.path("timeline").path("date_time").asText());
        assertEquals(2, json.path("timeline").size());
        assertFalse(json.has("tracking"));
        assertEquals(false, json.get("isPassed").booleanValue());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "PASS, COMPLETE", "FIX, NEED_FIX", "PENDING, PENDING", ", PENDING", "UNKNOWN, PENDING"
    })
    void everyItemNeedsApproval(String approval, String expected) {
        var owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        var profile = new com.seaman.model.response.DocumentRequestItemResponse();
        profile.setStorageScope("PROFILE");
        profile.setDocumentMasterRequestItemCode("MRI002");
        profile.setApproveStatus(approval);
        profile.setNote("Review note");
        var support = new com.seaman.model.response.DocumentRequestItemResponse();
        support.setStorageScope("REQUEST");
        support.setDocumentMasterRequestItemCode("MRI003");
        support.setApproveStatus("PASS");
        var file = new com.seaman.model.response.DocumentRequestItemFileResponse();
        file.setDocumentType("GENERAL");
        file.setSlotCode("MAIN");
        when(repository.findTimelineItems("request-id", "user-uuid")).thenReturn(java.util.List.of(profile, support));
        when(repository.findTimelineFiles("request-id", "user-uuid", java.util.List.of("MRI002"), false))
                .thenReturn(java.util.Map.of("MRI002", java.util.List.of(file)));
        when(repository.findTimelineFiles("request-id", "user-uuid", java.util.List.of("MRI003"), true))
                .thenReturn(java.util.Map.of("MRI003", java.util.List.of(file)));

        var response = service.timelineStatus("260700001", "DOCUMENT_REVIEW");
        assertEquals("PASS".equals(approval), response.getIsPassed());
        assertEquals(expected, response.getItems().get(0).getDocumentStatus());
        com.fasterxml.jackson.databind.JsonNode json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(response);
        assertEquals("Review note", json.at("/items/0/note").asText());
        assertEquals(approval, json.at("/items/0/approveStatus").asText(null));
    }

    @Test
    void otherStageReturnsEmptyItemsWithoutLoadingFiles() {
        DocumentRenewalRequestEntity owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id"); owned.setRequestNo("260700001");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        when(repository.latestTimelineStatus("request-id", "user-uuid", "DELIVERING"))
                .thenReturn(new com.seaman.model.response.DocumentRenewalTimelineStatusResponse.Timeline());
        com.seaman.model.response.DocumentRenewalTimelineStatusResponse response = service.timelineStatus("260700001", "DELIVERING");
        assertNull(response.getIsPassed());
        assertTrue(response.getItems().isEmpty());
        assertEquals("", response.getTimeline().getDateTime());
        verify(repository, never()).findTimelineItems(anyString(), anyString());
    }

    @Test
    void rejectsUnsupportedMobileStatusBeforeQuery() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.timelineStatus("260700001", "PAYMENT_PENDING"));
        assertEquals(com.seaman.constant.AppStatus.INVALID_FORMAT, exception.getCode());
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, exception.getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void mapsOwnedTimelineWithoutExposingInternalNote() {
        DocumentRenewalRequestEntity owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        DocumentRenewalTransactionEntity transaction = new DocumentRenewalTransactionEntity();
        transaction.setAction("SEND_BACK");
        transaction.setFromStatusNameTh("รอตรวจเอกสาร");
        transaction.setFromStatusNameEn("Document Review");
        transaction.setToStatusNameTh("รอตรวจเอกสาร");
        transaction.setToStatusNameEn("Document Review");
        transaction.setNote("internal admin note");
        transaction.setActionedBy("admin-id");
        transaction.setActionedAt(Date.from(LocalDateTime.of(2026, 7, 9, 15, 45)
                .atZone(ZoneId.of("Asia/Bangkok")).toInstant()));
        when(repository.findOwnedTransactions("request-id", "user-uuid"))
                .thenReturn(Collections.singletonList(transaction));

        DocumentRenewalTimelineResponse response = service.timeline("260700001");

        assertEquals("260700001", response.getRequestNo());
        assertEquals("รอตรวจเอกสาร", response.getItems().get(0).getFromStatus());
        assertEquals("รอตรวจเอกสาร", response.getItems().get(0).getToStatus());
        assertEquals("09/07/2026 15:45", response.getItems().get(0).getActionedAt());
        assertEquals("ส่งเอกสารกลับเพื่อแก้ไข", response.getItems().get(0).getDetail());
        assertFalse(response.getItems().get(0).getDetail().contains("internal"));
    }

    @Test
    void mapsEnglishDisplayDetailAndStatusName() {
        when(request.getAttribute(AppSys.LANGUAGE)).thenReturn("EN");
        DocumentRenewalRequestEntity owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        DocumentRenewalTransactionEntity transaction = new DocumentRenewalTransactionEntity();
        transaction.setAction("RESUBMIT");
        transaction.setFromStatusNameTh("รอตรวจเอกสาร");
        transaction.setFromStatusNameEn("Document Review");
        transaction.setToStatusNameTh("รอตรวจเอกสาร");
        transaction.setToStatusNameEn("Document Review");
        when(repository.findOwnedTransactions("request-id", "user-uuid"))
                .thenReturn(Collections.singletonList(transaction));

        DocumentRenewalTimelineResponse response = service.timeline("260700001");

        assertEquals("Corrected documents resubmitted", response.getItems().get(0).getDetail());
        assertEquals("Document Review", response.getItems().get(0).getFromStatus());
        assertEquals("Document Review", response.getItems().get(0).getToStatus());
    }

    @Test
    void returnsNullStatusNameWhenNoMobileStatusMappingInsteadOfFallingBackToCode() {
        DocumentRenewalRequestEntity owned = new DocumentRenewalRequestEntity();
        owned.setId("request-id");
        when(repository.findOwnedRequestByNo("260700001", "user-uuid")).thenReturn(owned);
        DocumentRenewalTransactionEntity transaction = new DocumentRenewalTransactionEntity();
        transaction.setAction("CREATE");
        // no fromStatusNameTh/En, toStatusNameTh/En set -> simulates a status with no mobile mapping
        when(repository.findOwnedTransactions("request-id", "user-uuid"))
                .thenReturn(Collections.singletonList(transaction));

        DocumentRenewalTimelineResponse response = service.timeline("260700001");

        assertNull(response.getItems().get(0).getFromStatus());
        assertNull(response.getItems().get(0).getToStatus());
    }

    @Test
    void rejectsInvalidRequestNumberBeforeQuery() {
        assertThrows(BusinessException.class, () -> service.timeline("invalid request"));
        verifyNoInteractions(repository);
    }
}
