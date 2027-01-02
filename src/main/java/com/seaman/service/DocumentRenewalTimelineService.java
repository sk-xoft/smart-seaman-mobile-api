package com.seaman.service;

import com.seaman.constant.AppStatus;
import com.seaman.constant.AppSys;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.DocumentRenewalTransactionEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.model.response.DocumentRenewalTimelineItemResponse;
import com.seaman.model.response.DocumentRenewalTimelineResponse;
import com.seaman.model.response.DocumentRenewalTimelineStatusResponse;
import com.seaman.model.response.DocumentRenewalTimelineStatusResponse.Tracking;
import com.seaman.model.response.DocumentRenewalTimelineStatusResponse.TrackingEvent;
import com.seaman.repository.DocumentRenewalFoundationRepository.DeliveryEvent;
import com.seaman.model.response.DocumentRequestItemResponse;
import com.seaman.model.response.DocumentRequestItemFileResponse;
import com.seaman.entity.DeliveryEntity;
import org.springframework.http.HttpStatus;
import java.util.Map;
import java.util.Collections;
import java.util.Arrays;
import java.util.stream.Collectors;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.servlet.http.HttpServletRequest;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class DocumentRenewalTimelineService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Bangkok");
    private static final DateTimeFormatter DISPLAY_DATE =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final DocumentRenewalFoundationRepository repository;
    private final HttpServletRequest httpServletRequest;
    private final ThailandPostTrackingService trackingService;

    public DocumentRenewalTimelineResponse timeline(String requestNoInput) {
        String requestNo = normalizeRequestNo(requestNoInput);
        String userUuid = currentUserUuid();
        DocumentRenewalRequestEntity request =
                repository.findOwnedRequestByNo(requestNo, userUuid);
        List<DocumentRenewalTransactionEntity> rows =
                repository.findOwnedTransactions(request.getId(), userUuid);
        List<DocumentRenewalTimelineItemResponse> items = new ArrayList<>();
        for (DocumentRenewalTransactionEntity row : rows) {
            items.add(map(row));
        }
        DocumentRenewalTimelineResponse response = new DocumentRenewalTimelineResponse();
        response.setRequestNo(requestNo);
        response.setItems(items);
        return response;
    }

    public DocumentRenewalTimelineStatusResponse timelineStatus(String requestNoInput, String codeInput) {
        String requestNo;
        try {
            requestNo = normalizeRequestNo(requestNoInput);
        } catch (BusinessException ex) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, AppStatus.INVALID_FORMAT, "requestNo");
        }
        String code = codeInput == null ? "" : codeInput.trim().toUpperCase(Locale.ROOT);
        if (!Arrays.asList("DOCUMENT_REVIEW", "MARINE_DEPARTMENT_RESULT", "DEPARTMENT_DOCUMENT_PICKUP",
                "DELIVERING", "DELIVERED").contains(code)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, AppStatus.INVALID_FORMAT, "documentMobileStatusCode");
        }
        String userUuid = currentUserUuid();
        DocumentRenewalRequestEntity request;
        try {
            request = repository.findOwnedRequestByNo(requestNo, userUuid);
        } catch (BusinessException ex) {
            if (AppStatus.DATA_NOT_FOUND.equals(ex.getCode())) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, AppStatus.DATA_NOT_FOUND, "data");
            }
            throw ex;
        }
        DocumentRenewalTimelineStatusResponse response = new DocumentRenewalTimelineStatusResponse();
        response.setRequestNo(request.getRequestNo());
        response.setDocumentMobileStatusCode(code);
        response.setTimeline(repository.latestTimelineStatus(request.getId(), userUuid, code));
        if ("DOCUMENT_REVIEW".equals(code)) {
            List<DocumentRequestItemResponse> items = reviewItems(request.getId(), userUuid);
            response.setItems(items);
            response.setIsPassed(items.stream().allMatch(item -> "COMPLETE".equals(item.getDocumentStatus())));
        } else if ("DELIVERED".equals(code)) {
            response.setItems(null);
            List<DeliveryEntity> deliveries = repository.findOwnedDeliveries(request.getId(), userUuid);
            String trackingNo = deliveries.isEmpty() || deliveries.get(0).getTrackingNo() == null
                    ? "" : deliveries.get(0).getTrackingNo().trim();
            response.setTrackingNo(trackingNo);
            List<DeliveryEvent> events = trackingNo.isEmpty() || "0".equals(trackingNo)
                    ? List.of()
                    : repository.findOwnedDeliveryEvents(request.getId(), userUuid, deliveries.getFirst().getId(), trackingNo);
            response.setTracking(events.isEmpty() ? trackingService.track(trackingNo) : storedTracking(events));
        }
        return response;
    }

    private Tracking storedTracking(List<DeliveryEvent> events) {
        Tracking tracking = new Tracking();
        tracking.setStatus("AVAILABLE");
        var lastUpdated = events.getFirst().recordedAt();
        for (DeliveryEvent row : events) {
            TrackingEvent event = new TrackingEvent();
            event.setTime(row.time().atZone(BUSINESS_ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            event.setStatus(row.status());
            event.setLocation(row.location());
            event.setPostcode(row.postcode());
            event.setStatusCode(row.statusCode());
            event.setCurrent(tracking.getEvents().isEmpty());
            tracking.getEvents().add(event);
            if (row.recordedAt().isAfter(lastUpdated)) lastUpdated = row.recordedAt();
        }
        tracking.setLastUpdated(lastUpdated.toString());
        return tracking;
    }

    private List<DocumentRequestItemResponse> reviewItems(String requestId, String userUuid) {
        List<DocumentRequestItemResponse> items = repository.findTimelineItems(requestId, userUuid);
        if (items.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, AppStatus.EXCEPTION_TECHNICAL, "documentRenewalRequestItems");
        }
        List<String> profileCodes = items.stream().filter(item -> !"REQUEST".equals(item.getStorageScope()))
                .map(DocumentRequestItemResponse::getDocumentMasterRequestItemCode).distinct().collect(Collectors.toList());
        List<String> requestCodes = items.stream().filter(item -> "REQUEST".equals(item.getStorageScope()))
                .map(DocumentRequestItemResponse::getDocumentMasterRequestItemCode).distinct().collect(Collectors.toList());
        Map<String, List<DocumentRequestItemFileResponse>> profiles = repository.findTimelineFiles(requestId, userUuid, profileCodes, false);
        Map<String, List<DocumentRequestItemFileResponse>> requests = repository.findTimelineFiles(requestId, userUuid, requestCodes, true);
        for (DocumentRequestItemResponse item : items) {
            boolean requestScope = "REQUEST".equals(item.getStorageScope());
            List<DocumentRequestItemFileResponse> files = (requestScope ? requests : profiles)
                    .getOrDefault(item.getDocumentMasterRequestItemCode(), Collections.emptyList());
            String status = documentStatus(item.getDocumentMasterRequestItemCode(), files);
            if ("FIX".equals(item.getApproveStatus()) && !files.isEmpty()) {
                status = "NEED_FIX";
            } else if ("COMPLETE".equals(status) && !"PASS".equals(item.getApproveStatus())) {
                status = "PENDING";
            }
            item.setDocumentStatus(status);
            if (!files.isEmpty()) item.setFiles(files);
            if (requestScope) {
                item.setFileUploaded(files.isEmpty() ? 0 : 1);
                if (!files.isEmpty()) {
                    DocumentRequestItemFileResponse first = files.get(0);
                    item.setDocumentType(first.getDocumentType());
                    item.setFilePath(first.getFilePath());
                    item.setFileUploadedAt(first.getFileUploadedAt());
                    item.setCheckResult(first.getCheckResult());
                    item.setCheckNote(first.getCheckNote());
                }
            }
        }
        return items;
    }

    private String documentStatus(String code, List<DocumentRequestItemFileResponse> files) {
        if (files.isEmpty()) return "MISSING";
        if (files.stream().anyMatch(file -> "fix".equalsIgnoreCase(file.getCheckResult()))) return "NEED_FIX";
        if ("MRI001".equals(code)) {
            boolean front = hasFile(files, "ID_CARD", "FRONT");
            boolean back = hasFile(files, "ID_CARD", "BACK");
            return hasFile(files, "ID_CARD", "MAIN") || hasFile(files, "PASSPORT", "MAIN") || (front && back)
                    ? "COMPLETE" : "INCOMPLETE";
        }
        return hasFile(files, "GENERAL", "MAIN") ? "COMPLETE" : "INCOMPLETE";
    }

    private boolean hasFile(List<DocumentRequestItemFileResponse> files, String type, String slot) {
        return files.stream().anyMatch(file -> type.equals(file.getDocumentType()) && slot.equals(file.getSlotCode()));
    }

    private DocumentRenewalTimelineItemResponse map(DocumentRenewalTransactionEntity row) {
        DocumentRenewalTimelineItemResponse response =
                new DocumentRenewalTimelineItemResponse();
        boolean english = isEnglish();
        response.setAction(row.getAction());
        response.setFromStatus(mobileStatusName(row.getFromStatusNameTh(), row.getFromStatusNameEn(), english));
        response.setToStatus(mobileStatusName(row.getToStatusNameTh(), row.getToStatusNameEn(), english));
        if (row.getActionedAt() != null) {
            response.setActionedAt(row.getActionedAt().toInstant()
                    .atZone(BUSINESS_ZONE).format(DISPLAY_DATE));
        }
        response.setDetail(displayDetail(row.getAction(), english));
        return response;
    }

    private String mobileStatusName(String nameTh, String nameEn, boolean english) {
        return english ? nameEn : nameTh;
    }

    private String displayDetail(String action, boolean english) {
        if (english) {
            if ("CREATE".equals(action)) return "Renewal request created";
            if ("SEND_BACK".equals(action)) return "Documents returned for correction";
            if ("RESUBMIT".equals(action)) return "Corrected documents resubmitted";
            if ("CHECK_DOCS".equals(action)) return "Document review completed";
            if ("SUBMIT_TO_DEPT".equals(action)) return "Submitted to the Marine Department";
            if ("RECORD_DEPT_RESULT".equals(action)) return "Marine Department result recorded";
            if ("RECEIVE_FROM_DEPT".equals(action)) return "Document received from the Marine Department";
            if ("RECORD_DELIVERY".equals(action)) return "Document delivery started";
            if ("DELIVERY_COMPLETE".equals(action)) return "Document delivered";
            if ("CANCEL".equals(action)) return "Renewal request cancelled";
            return "Renewal status updated";
        }
        if ("CREATE".equals(action)) return "สร้างคำขอต่ออายุเอกสารแล้ว";
        if ("SEND_BACK".equals(action)) return "ส่งเอกสารกลับเพื่อแก้ไข";
        if ("RESUBMIT".equals(action)) return "ส่งเอกสารแก้ไขเพื่อตรวจสอบอีกครั้งแล้ว";
        if ("CHECK_DOCS".equals(action)) return "ตรวจเอกสารเรียบร้อยแล้ว";
        if ("SUBMIT_TO_DEPT".equals(action)) return "ยื่นคำขอต่อกรมเจ้าท่าแล้ว";
        if ("RECORD_DEPT_RESULT".equals(action)) return "บันทึกผลจากกรมเจ้าท่าแล้ว";
        if ("RECEIVE_FROM_DEPT".equals(action)) return "รับเอกสารจากกรมเจ้าท่าแล้ว";
        if ("RECORD_DELIVERY".equals(action)) return "เริ่มจัดส่งเอกสารแล้ว";
        if ("DELIVERY_COMPLETE".equals(action)) return "จัดส่งเอกสารสำเร็จแล้ว";
        if ("CANCEL".equals(action)) return "ยกเลิกคำขอต่ออายุแล้ว";
        return "อัปเดตสถานะคำขอต่ออายุแล้ว";
    }

    private boolean isEnglish() {
        return "EN".equalsIgnoreCase(
                (String) httpServletRequest.getAttribute(AppSys.LANGUAGE));
    }

    private String currentUserUuid() {
        UsersEntity user = (UsersEntity) httpServletRequest.getAttribute("userObject");
        if (user == null || user.getMobileUuid() == null || user.getMobileUuid().trim().isEmpty()) {
            throw new BusinessException(AppStatus.USERNAME_IS_NOT_FOUND_SECURITY_CONTEXT, "userObject");
        }
        return user.getMobileUuid();
    }

    private String normalizeRequestNo(String value) {
        if (value == null || value.trim().isEmpty() || value.trim().length() > 20
                || !value.trim().matches("[A-Za-z0-9_-]+")) {
            throw new BusinessException(AppStatus.INVALID_FORMAT, "requestNo");
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }
}
