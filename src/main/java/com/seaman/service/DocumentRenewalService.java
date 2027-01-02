package com.seaman.service;

import com.seaman.constant.AppStatus;
import com.seaman.constant.AppSys;
import com.seaman.entity.DocumentEntity;
import com.seaman.entity.DocumentRenewalPriceEntity;
import com.seaman.entity.DocumentRenewalStatusEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.model.response.DocumentResponse;
import com.seaman.model.response.DocumentRenewalMobileStatusResponse;
import com.seaman.model.response.DocumentRenewalPriceResponse;
import com.seaman.model.response.DocumentRenewalStatusResponse;
import com.seaman.repository.DocumentRepository;
import com.seaman.repository.DocumentRenewalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DocumentRenewalService {
    private final DocumentRenewalRepository repository;
    private final DocumentRepository documentRepository;
    private final HttpServletRequest httpServletRequest;

    public List<DocumentRenewalStatusResponse> statuses() {
        return repository.findActiveStatuses().stream().map(this::mapStatus).collect(Collectors.toList());
    }

    public List<DocumentResponse> documents() {
        UsersEntity user = (UsersEntity) httpServletRequest.getAttribute("userObject");
        if (user == null || user.getMobileUuid() == null || user.getMobileUuid().trim().isEmpty()) {
            throw new BusinessException(AppStatus.USERNAME_IS_NOT_FOUND_SECURITY_CONTEXT, "userObject");
        }
        return documentRepository.findRenewalDocuments(user.getMobileUuid()).stream()
                .map(this::mapDocument)
                .collect(Collectors.toList());
    }

    public DocumentRenewalPriceResponse price(String documentCode) {
        String normalizedCode = normalizeDocumentCode(documentCode);
        List<DocumentRenewalPriceEntity> prices = repository.findActivePrices(normalizedCode);
        if (prices.isEmpty()) {
            throw new BusinessException(AppStatus.DATA_NOT_FOUND, "documentCode");
        }
        if (prices.size() != 1) {
            throw new BusinessException(AppStatus.EXCEPTION_DATABASE,
                    "Duplicate active renewal price for " + normalizedCode);
        }
        DocumentRenewalPriceEntity price = prices.get(0);
        DocumentRenewalPriceResponse response = new DocumentRenewalPriceResponse();
        response.setPriceSettingId(price.getId());
        response.setDocumentCode(price.getDocumentCode());
        response.setGovernmentFee(money(price.getGovernmentFee()));
        response.setDocumentProcessingFee(money(price.getDocumentProcessingFee()));
        response.setShippingFee(money(price.getShippingFee()));
        response.setShippingDiscount(money(price.getShippingDiscount()));
        response.setServiceFeeDiscount(money(price.getServiceFeeDiscount()));
        response.setEffectiveFrom(price.getEffectiveFrom());
        response.setEffectiveTo(price.getEffectiveTo());
        BigDecimal total = response.getGovernmentFee().add(response.getDocumentProcessingFee())
                .add(response.getShippingFee()).subtract(response.getShippingDiscount())
                .subtract(response.getServiceFeeDiscount());
        if (total.signum() < 0) {
            throw new BusinessException(AppStatus.EXCEPTION_DATABASE,
                    "Renewal price discounts exceed fees for " + normalizedCode);
        }
        response.setTotal(total);
        return response;
    }

    private String normalizeDocumentCode(String documentCode) {
        if (documentCode == null || documentCode.trim().isEmpty()
                || documentCode.trim().length() > 10
                || !documentCode.trim().matches("[A-Za-z0-9_-]+")) {
            throw new BusinessException(AppStatus.INVALID_FORMAT, "documentCode");
        }
        return documentCode.trim().toUpperCase(Locale.ROOT);
    }

    private BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private DocumentRenewalStatusResponse mapStatus(DocumentRenewalStatusEntity entity) {
        DocumentRenewalStatusResponse response = new DocumentRenewalStatusResponse();
        response.setId(entity.getId());
        response.setDocumentStatusCode(entity.getDocumentStatusCode());
        response.setNameTh(entity.getNameTh());
        response.setNameEn(entity.getNameEn());
        response.setCssColor(entity.getCssColor());
        response.setMobileStatus(mobileStatus(
                entity.getDocumentMobileStatusCode(),
                entity.getDocumentMobileStatusNameTh(),
                entity.getDocumentMobileStatusNameEn()));
        response.setProgressStep(response.getMobileStatus() == null
                ? null : response.getMobileStatus().getStep());
        response.setCorrection("Pending Applicant Correction".equals(entity.getNameEn()));
        response.setTerminal("Cancelled".equals(entity.getNameEn()) || "Delivered".equals(entity.getNameEn()));
        return response;
    }

    private DocumentRenewalMobileStatusResponse mobileStatus(
            String code, String nameTh, String nameEn) {
        Integer step = progressStep(code);
        if (step == null) return null;
        DocumentRenewalMobileStatusResponse response =
                new DocumentRenewalMobileStatusResponse();
        response.setDocumentMobileStatusCode(code);
        response.setNameTh(nameTh);
        response.setNameEn(nameEn);
        response.setStep(step);
        return response;
    }

    private Integer progressStep(String code) {
        if ("DOCUMENT_REVIEW".equals(code)) return 1;
        if ("MARINE_DEPARTMENT_RESULT".equals(code)) return 2;
        if ("DEPARTMENT_DOCUMENT_PICKUP".equals(code)) return 3;
        if ("DELIVERING".equals(code)) return 4;
        if ("DELIVERED".equals(code)) return 5;
        return null;
    }

    private DocumentResponse mapDocument(DocumentEntity entity) {
        String language = httpServletRequest.getHeader(AppSys.HEADER_ACCEPT_LANGUAGE);
        DocumentResponse response = new DocumentResponse();
        response.setDocumentCode(entity.getDocumentCode());
        response.setDocumentName(AppSys.LANG_EN.equalsIgnoreCase(language)
                ? entity.getDocumentNameEn()
                : entity.getDocumentNameTh());
        response.setDocumentNameTh(entity.getDocumentNameTh());
        response.setDocumentMobileStatusCode(entity.getDocumentMobileStatusCode());
        response.setDocumentRenewalStatusNameTh(entity.getDocumentRenewalStatusNameTh());
        response.setDocumentRenewalStatusNameEn(entity.getDocumentRenewalStatusNameEn());
        return response;
    }
}
