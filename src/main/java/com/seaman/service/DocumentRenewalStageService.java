package com.seaman.service;

import com.seaman.constant.AppStatus;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.DocumentRenewalStatusEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.exception.DocumentRenewalStageException;
import org.springframework.http.HttpStatus;
import com.seaman.model.response.DocumentRenewalMobileStatusResponse;
import com.seaman.model.response.DocumentRenewalStageItemResponse;
import com.seaman.model.response.DocumentRenewalStageResponse;
import com.seaman.model.response.DocumentRenewalSummaryStatusResponse;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import com.seaman.repository.DocumentRenewalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DocumentRenewalStageService {
    private static final int DELIVERED_STEP = 5;

    private final DocumentRenewalFoundationRepository foundationRepository;
    private final DocumentRenewalRepository renewalRepository;
    private final HttpServletRequest httpServletRequest;

    public DocumentRenewalStageResponse stage(String requestNoInput) {
        try {
            return loadStage(requestNoInput);
        } catch (org.springframework.dao.DataAccessException ex) {
            throw new DocumentRenewalStageException(HttpStatus.INTERNAL_SERVER_ERROR,
                    AppStatus.EXCEPTION_TECHNICAL, "Technical exception");
        }
    }

    private DocumentRenewalStageResponse loadStage(String requestNoInput) {
        String requestNo = normalizeRequestNo(requestNoInput);
        String userUuid = currentUserUuid();
        DocumentRenewalRequestEntity request;
        try {
            request = foundationRepository.findOwnedRequestByNo(requestNo, userUuid);
        } catch (BusinessException ex) {
            if (AppStatus.DATA_NOT_FOUND.equals(ex.getCode())) {
                throw new DocumentRenewalStageException(HttpStatus.BAD_REQUEST, AppStatus.DATA_NOT_FOUND, "data");
            }
            throw ex;
        }
        if (request.getStatusCode() == null || request.getStatusCode().isEmpty()) {
            throw new DocumentRenewalStageException(HttpStatus.BAD_REQUEST, AppStatus.EXCEPTION_TECHNICAL, "documentRenewalStatus");
        }

        DocumentRenewalSummaryStatusResponse currentStatus = status(request);
        Integer currentStep = currentStatus.getStep();

        DocumentRenewalStageResponse response = new DocumentRenewalStageResponse();
        response.setRequestNo(request.getRequestNo());
        response.setCurrentStatus(currentStatus);
        response.setStages(stages(currentStep));
        return response;
    }

    private List<DocumentRenewalStageItemResponse> stages(Integer currentStep) {
        Map<Integer, DocumentRenewalStatusEntity> ladder = new LinkedHashMap<>();
        for (DocumentRenewalStatusEntity row : renewalRepository.findActiveStatuses()) {
            Integer step = progressStep(row.getDocumentMobileStatusCode());
            if (step == null || ladder.containsKey(step)) continue;
            ladder.put(step, row);
        }
        List<DocumentRenewalStageItemResponse> result = new ArrayList<>();
        for (int step = 1; step <= DELIVERED_STEP; step++) {
            DocumentRenewalStatusEntity row = ladder.get(step);
            if (row == null) {
                throw new DocumentRenewalStageException(HttpStatus.BAD_REQUEST, AppStatus.EXCEPTION_TECHNICAL, "documentRenewalStageLadder");
            }
            result.add(stageItem(row, step, currentStep));
        }
        return result;
    }

    private DocumentRenewalStageItemResponse stageItem(
            DocumentRenewalStatusEntity row, int step, Integer currentStep) {
        DocumentRenewalStageItemResponse item = new DocumentRenewalStageItemResponse();
        item.setStep(step);
        item.setDocumentMobileStatusCode(row.getDocumentMobileStatusCode());
        item.setNameTh(orEmpty(row.getDocumentMobileStatusNameTh()));
        item.setNameEn(orEmpty(row.getDocumentMobileStatusNameEn()));
        item.setState(state(step, currentStep));
        return item;
    }

    private String state(int step, Integer currentStep) {
        if (currentStep == null) return "PENDING";
        if (step < currentStep) return "DONE";
        if (step == currentStep) return step == DELIVERED_STEP ? "DONE" : "CURRENT";
        return "PENDING";
    }

    private DocumentRenewalSummaryStatusResponse status(DocumentRenewalRequestEntity request) {
        DocumentRenewalSummaryStatusResponse status = new DocumentRenewalSummaryStatusResponse();
        status.setId(request.getDocumentStatusId());
        status.setDocumentStatusCode(request.getStatusCode());
        status.setNameTh(orEmpty(request.getStatusNameTh()));
        status.setNameEn(orEmpty(request.getStatusNameEn()));
        status.setCssColor(orEmpty(request.getStatusCssColor()));
        status.setMobileStatus(mobileStatus(
                request.getDocumentMobileStatusCode(),
                request.getDocumentMobileStatusNameTh(),
                request.getDocumentMobileStatusNameEn()));
        status.setStep(status.getMobileStatus() == null
                ? null : status.getMobileStatus().getStep());
        return status;
    }

    private DocumentRenewalMobileStatusResponse mobileStatus(
            String code, String nameTh, String nameEn) {
        Integer step = progressStep(code);
        if (step == null) return null;
        DocumentRenewalMobileStatusResponse response =
                new DocumentRenewalMobileStatusResponse();
        response.setDocumentMobileStatusCode(code);
        response.setNameTh(orEmpty(nameTh));
        response.setNameEn(orEmpty(nameEn));
        response.setStep(step);
        return response;
    }

    private String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private Integer progressStep(String code) {
        if ("DOCUMENT_REVIEW".equals(code)) return 1;
        if ("MARINE_DEPARTMENT_RESULT".equals(code)) return 2;
        if ("DEPARTMENT_DOCUMENT_PICKUP".equals(code)) return 3;
        if ("DELIVERING".equals(code)) return 4;
        if ("DELIVERED".equals(code)) return DELIVERED_STEP;
        return null;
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
            throw new DocumentRenewalStageException(HttpStatus.BAD_REQUEST, AppStatus.INVALID_FORMAT, "requestNo");
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }
}
