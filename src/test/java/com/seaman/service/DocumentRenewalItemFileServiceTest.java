package com.seaman.service;

import com.seaman.constant.DocumentRenewalAction;
import com.seaman.constant.DocumentRenewalStatus;
import com.seaman.event.DocumentRenewalResubmittedEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.seaman.entity.RenewalRequestItemEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.model.response.DocumentRequestItemUploadResponse;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentRenewalItemFileServiceTest {
    @Mock DocumentRenewalFoundationRepository repository;
    @Mock DocumentRenewalRequestItemFileService requestItemFileService;
    @Mock HttpServletRequest request;
    @Mock MultipartFile file;
    @Mock ApplicationEventPublisher publisher;

    private DocumentRenewalItemFileService service;
    private String requestNo;
    private String documentRequestItemCode;

    @BeforeEach
    void setUp() {
        service = new DocumentRenewalItemFileService(repository, requestItemFileService,
                new DocumentRenewalResubmitService(repository, request, publisher), request);
        requestNo = "260700001";
        documentRequestItemCode = "MRI001";
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("user-uuid");
        lenient().when(request.getAttribute("userObject")).thenReturn(user);
    }

    private void prepareCorrection() {
        RenewalRequestItemEntity item = correctionItem("FIX");
        item.setDocumentMasterRequestItemCode("MRI004");
        item.setDocumentStatusId("correction-id");
        item.setNote("เอกสารไม่ชัดเจน");
        when(repository.lockOwnedRequestItem(requestNo, "MRI004", "user-uuid")).thenReturn(item);
        DocumentRequestItemUploadResponse upload = new DocumentRequestItemUploadResponse();
        upload.setComplete(true);
        when(requestItemFileService.upload("request-item-id", "MRI004", "GENERAL", "MAIN", file))
                .thenReturn(upload);
        when(repository.resetCorrectedItemForReview("request-id", "request-item-id")).thenReturn(true);
    }

    @Test
    void lastCorrectionAutomaticallyReturnsRequestToReview() {
        prepareCorrection();
        when(repository.findActiveStatusId(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW))
                .thenReturn("review-id");

        assertEquals(requestNo, service.upload(requestNo, "MRI004", "GENERAL", "MAIN", file).getRequestNo());

        verify(repository).markResubmitted("request-id");
        verify(repository).updateStatus("request-id", "correction-id", "review-id");
        verify(repository).appendTransaction("request-id", DocumentRenewalAction.RESUBMIT,
                DocumentRenewalStatus.PENDING_APPLICANT_CORRECTION,
                DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW,
                "Corrected documents resubmitted", "user-uuid");
        verify(publisher).publishEvent(any(DocumentRenewalResubmittedEvent.class));
    }

    @Test
    void correctedItemReturnsToPendingWhileOtherFixesRemain() {
        prepareCorrection();
        when(repository.countFixItems("request-id")).thenReturn(1);

        service.upload(requestNo, "MRI004", "GENERAL", "MAIN", file);

        verify(repository).resetCorrectedItemForReview("request-id", "request-item-id");
        verify(repository, never()).markResubmitted(anyString());
        verifyNoInteractions(publisher);
    }

    @Test
    void replacesFixItemForOwnedCorrectionRequest() {
        RenewalRequestItemEntity item = correctionItem("FIX");
        when(repository.lockOwnedRequestItem(
                requestNo, documentRequestItemCode, "user-uuid")).thenReturn(item);
        DocumentRequestItemUploadResponse expected = new DocumentRequestItemUploadResponse();
        when(requestItemFileService.upload("request-item-id", "MRI001", "ID_CARD", "FRONT", file))
                .thenReturn(expected);

        assertEquals(expected, service.upload(
                requestNo, documentRequestItemCode, "ID_CARD", "FRONT", file));
        assertEquals("request-id", expected.getRequestId());
        assertEquals("260700001", expected.getRequestNo());
        verify(requestItemFileService).upload(
                "request-item-id", "MRI001", "ID_CARD", "FRONT", file);
        verify(repository, never()).resetCorrectedItemForReview(anyString(), anyString());
    }

    @Test
    void storesRequestScopedCorrectionFileOnRenewalRequestItem() {
        RenewalRequestItemEntity item = correctionItem("FIX");
        item.setId("request-item-id");
        item.setStorageScope("REQUEST");
        when(repository.lockOwnedRequestItem(
                requestNo, documentRequestItemCode, "user-uuid")).thenReturn(item);
        DocumentRequestItemUploadResponse expected = new DocumentRequestItemUploadResponse();
        when(requestItemFileService.upload("request-item-id", "MRI001", "ID_CARD", "FRONT", file))
                .thenReturn(expected);

        assertEquals(expected, service.upload(
                requestNo, documentRequestItemCode, "ID_CARD", "FRONT", file));
        assertEquals("request-id", expected.getRequestId());
        assertEquals("260700001", expected.getRequestNo());
        verify(requestItemFileService).upload(
                "request-item-id", "MRI001", "ID_CARD", "FRONT", file);
    }

    @Test
    void storesRequestScopedFileOnUnpaidDraftBeforePayment() {
        RenewalRequestItemEntity item = correctionItem("PENDING");
        item.setId("request-item-id");
        item.setStorageScope("REQUEST");
        item.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        when(repository.lockOwnedRequestItem(
                requestNo, documentRequestItemCode, "user-uuid")).thenReturn(item);
        DocumentRequestItemUploadResponse expected = new DocumentRequestItemUploadResponse();
        expected.setComplete(true);
        when(requestItemFileService.upload("request-item-id", "MRI001", "ID_CARD", "FRONT", file))
                .thenReturn(expected);

        assertEquals(expected, service.upload(
                requestNo, documentRequestItemCode, "ID_CARD", "FRONT", file));
        assertEquals("request-id", expected.getRequestId());
        assertEquals("260700001", expected.getRequestNo());
        verify(requestItemFileService).upload(
                "request-item-id", "MRI001", "ID_CARD", "FRONT", file);
        verify(repository, never()).resetCorrectedItemForReview(anyString(), anyString());
    }

    @Test
    void storesProfileScopedItemOnRequestScopedTableOnUnpaidDraftBeforePayment() {
        RenewalRequestItemEntity item = correctionItem("PENDING");
        item.setStorageScope("PROFILE");
        item.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        when(repository.lockOwnedRequestItem(
                requestNo, documentRequestItemCode, "user-uuid")).thenReturn(item);
        DocumentRequestItemUploadResponse expected = new DocumentRequestItemUploadResponse();
        when(requestItemFileService.upload("request-item-id", "MRI001", "ID_CARD", "FRONT", file))
                .thenReturn(expected);

        assertEquals(expected, service.upload(
                requestNo, documentRequestItemCode, "ID_CARD", "FRONT", file));
        assertEquals("request-id", expected.getRequestId());
        assertEquals("260700001", expected.getRequestNo());
        verify(requestItemFileService).upload(
                "request-item-id", "MRI001", "ID_CARD", "FRONT", file);
    }

    @Test
    void rejectsRequestOutsideCorrectionState() {
        RenewalRequestItemEntity item = correctionItem("FIX");
        item.setStatusNameEn(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW.getMasterNameEn());
        when(repository.lockOwnedRequestItem(
                requestNo, documentRequestItemCode, "user-uuid")).thenReturn(item);

        assertThrows(BusinessException.class,
                () -> service.upload(requestNo, documentRequestItemCode, "GENERAL", "MAIN", file));
        verifyNoInteractions(requestItemFileService);
    }

    @Test
    void rejectsItemThatWasNotMarkedForCorrection() {
        when(repository.lockOwnedRequestItem(requestNo, documentRequestItemCode, "user-uuid"))
                .thenReturn(correctionItem("PASS"));

        assertThrows(BusinessException.class,
                () -> service.upload(requestNo, documentRequestItemCode, "GENERAL", "MAIN", file));
        verifyNoInteractions(requestItemFileService);
    }

    @Test
    void rejectsInvalidIdentifiersBeforeDatabaseAccess() {
        assertThrows(BusinessException.class,
                () -> service.upload("invalid request", documentRequestItemCode,
                        "GENERAL", "MAIN", file));
        verifyNoInteractions(repository, requestItemFileService);
    }

    private RenewalRequestItemEntity correctionItem(String approveStatus) {
        RenewalRequestItemEntity item = new RenewalRequestItemEntity();
        item.setId("request-item-id");
        item.setRequestId("request-id");
        item.setRequestNo("260700001");
        item.setDocumentMasterRequestItemCode("MRI001");
        item.setStorageScope("PROFILE");
        item.setApproveStatus(approveStatus);
        item.setStatusNameEn(DocumentRenewalStatus.PENDING_APPLICANT_CORRECTION.getMasterNameEn());
        return item;
    }
}
