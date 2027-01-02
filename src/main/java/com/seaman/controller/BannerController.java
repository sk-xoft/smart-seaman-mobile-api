package com.seaman.controller;

import com.seaman.constant.AppStatus;
import com.seaman.constant.AppSys;
import com.seaman.constant.Routes;
import com.seaman.model.common.SuccessResponse;
import com.seaman.model.response.BannerResponse;
import com.seaman.service.BannerService;
import com.seaman.service.MessageCodeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import net.sf.jmimemagic.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Base64;

import static org.springframework.http.ResponseEntity.ok;

@Tag(name = "Banners", description = "Banner โฆษณาและประชาสัมพันธ์")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
public class BannerController extends  BaseController{

    private final MessageCodeService messageCodeService;

    private final BannerService bannerService;

    @Operation(summary = "รายการ Banner", description = "ดึงรายการ Banner โฆษณาและประชาสัมพันธ์ทั้งหมด")
    @GetMapping(Routes.BANNER)
    public ResponseEntity<SuccessResponse<BannerResponse>> listBanner(HttpServletRequest httpServletRequest) {

        String description = messageCodeService.getMessageDescription(AppStatus.SUCCESS_CODE, (String) httpServletRequest.getAttribute(AppSys.LANGUAGE));

        return ok(SuccessResponse.builder(
                AppStatus.SUCCESS_CODE,
                description,
                bannerService.listBanner()
        ).build());
    }

    @Operation(summary = "รูปภาพ Banner", description = "ดาวน์โหลดรูปภาพ Banner (รองรับ PNG, JPEG)")
    @GetMapping(Routes.PREVIEW_PIC_BANNER)
    @ResponseStatus(HttpStatus.OK)
    public HttpEntity<byte[]> getImageBanner(
            @Parameter(description = "Banner ID", required = true) @RequestParam("bannerId") String bannerId) throws MagicMatchNotFoundException, MagicException, MagicParseException {

        String fileBase64 = bannerService.previewBanner(bannerId);

        // 1. download img your location...
        byte[] content = Base64.getDecoder().decode(fileBase64);

        MagicMatch match = Magic.getMagicMatch(content);
        String mimeType = match.getMimeType();
        HttpHeaders headers = new HttpHeaders();

        if("image/png".equals(mimeType)) {
            headers.setContentType(MediaType.IMAGE_PNG);
        }

        if("image/jpeg".equals(mimeType)) {
            headers.setContentType(MediaType.IMAGE_JPEG);
        }

        if("application/pdf".equals(mimeType)) {
            headers.setContentType(MediaType.APPLICATION_PDF);
        }

        headers.setContentLength(content.length);

        return new HttpEntity<byte[]>(content, headers);
    }
    

}
