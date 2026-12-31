package com.seaman.entity;

import lombok.Getter;
import lombok.Setter;

import java.util.Date;

@Getter @Setter
public class RenewalRequestItemEntity {
    public static final String REUPLOAD_SUFFIX = "(อัพโหลดใหม่สำเร็จ)";

    private String id;
    private String requestId;
    private String requestNo;
    private String documentMasterRequestItemCode;
    private String storageScope;
    private String documentNameTh;
    private String documentNameEn;
    private Integer sortOrder;
    private String approveStatus;
    private String note;
    private String documentStatusId;
    private String statusNameEn;
    private Date createdAt;
    private Date updatedAt;
}
