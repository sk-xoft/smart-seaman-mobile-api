package com.seaman.repository;

import com.seaman.constant.DocumentRenewalStatus;
import com.seaman.entity.RenewalRequestItemEntity;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.DocumentRenewalTransactionEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DocumentRenewalFoundationRepositoryTest {
    private NamedParameterJdbcTemplate template;
    private DocumentRenewalFoundationRepository repository;

    @BeforeEach
    void setUp() {
        template = mock(NamedParameterJdbcTemplate.class);
        repository = new DocumentRenewalFoundationRepository();
        ReflectionTestUtils.setField(repository, "template", template);
    }

    @Test
    void deliveryHistoryRequiresActiveOwnerAndCurrentParcelAndOrdersTiesById() {
        var db = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).build();
        try {
            var jdbc = new NamedParameterJdbcTemplate(db);
            repository.template = jdbc;
            var sql = jdbc.getJdbcOperations();
            sql.execute("SET MODE MySQL");
            sql.execute("CREATE TABLE m_document_request (id VARCHAR, mobile_user_uuid VARCHAR, is_active VARCHAR)");
            sql.execute("CREATE TABLE m_delivery (id VARCHAR, request_id VARCHAR, tracking_no VARCHAR)");
            sql.execute("""
                    CREATE TABLE m_delivery_transaction (id INT, delivery_id VARCHAR, tracking_no VARCHAR,
                        status_date TIMESTAMP, status_description VARCHAR, location VARCHAR, postcode VARCHAR,
                        status_code VARCHAR, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)
                    """);
            sql.execute("INSERT INTO m_document_request VALUES ('r','owner','YES'), ('r2','owner','NO')");
            sql.execute("INSERT INTO m_delivery VALUES ('d','r',' ABC '), ('d2','r2','ABC')");
            sql.execute("""
                    INSERT INTO m_delivery_transaction (id,delivery_id,tracking_no,status_date,status_description) VALUES
                    (1,'d','ABC','2026-12-21 10:00:00','Out for delivery'),
                    (2,'d','ABC','2026-12-21 10:00:00','Delivered'),
                    (3,'d','ABC','2026-12-20 10:00:00','Accepted'),
                    (4,'d','OLD','2026-12-22 10:00:00','Previous parcel'),
                    (5,'d2','ABC','2026-12-23 10:00:00','Other delivery')
                    """);
            var events = repository.findOwnedDeliveryEvents("r", "owner", "d", "ABC");
            assertEquals(java.util.List.of("Delivered", "Out for delivery", "Accepted"),
                    events.stream().map(event -> event.status()).toList());
            assertTrue(repository.findOwnedDeliveryEvents("r", "other", "d", "ABC").isEmpty());
            assertTrue(repository.findOwnedDeliveryEvents("r", "owner", "d", "OLD").isEmpty());
            assertTrue(repository.findOwnedDeliveryEvents("r2", "owner", "d2", "ABC").isEmpty());
            assertTrue(repository.findOwnedDeliveryEvents("r2", "owner", "d", "ABC").isEmpty());
        } finally {
            db.shutdown();
        }
    }

    @Test
    void timelineReadsApprovalAndNoteForOwnedRequest() {
        repository.findTimelineItems("request-id", "user-uuid");
        var sql = ArgumentCaptor.forClass(String.class);
        var params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).query(sql.capture(), params.capture(), any(RowMapper.class));
        assertTrue(sql.getValue().contains("i.approve_status"));
        assertTrue(sql.getValue().contains("i.note"));
        assertTrue(sql.getValue().contains("r.mobile_user_uuid=:mobileUserUuid"));
        assertEquals("user-uuid", params.getValue().getValue("mobileUserUuid"));
        assertEquals("request-id", params.getValue().getValue("requestId"));
    }

    @Test
    void hardDeleteRemovesOnlyRequestDeliveryHistoryBeforeDeliveries() {
        when(template.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        repository.hardDeleteRequest("request-id");

        var order = inOrder(template);
        var params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        order.verify(template).update(eq("DELETE t FROM m_delivery_transaction t "
                + "INNER JOIN m_delivery d ON d.id = t.delivery_id "
                + "WHERE d.request_id = :requestId"), params.capture());
        assertEquals("request-id", params.getValue().getValue("requestId"));
        order.verify(template).update(eq("DELETE FROM m_delivery WHERE request_id = :requestId"),
                same(params.getValue()));
    }

    @SuppressWarnings("unchecked")
    @Test
    void activeStatusLookupUsesStatusCode() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList("status-id"));

        String result = repository.findActiveStatusId(DocumentRenewalStatus.PAYMENT_PENDING);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).query(sql.capture(), parameters.capture(), any(RowMapper.class));
        assertEquals("status-id", result);
        assertTrue(sql.getValue().contains("document_status_code = :statusCode"));
        assertEquals("PAYMENT_PENDING", parameters.getValue().getValue("statusCode"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void locksOwnedItemByRequestNumberAndDocumentItemCode() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList(new RenewalRequestItemEntity()));

        repository.lockOwnedRequestItem("260700001", "MRI002", "user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).query(sql.capture(), parameters.capture(), any(RowMapper.class));
        assertTrue(sql.getValue().contains("r.request_no = :requestNo"));
        assertTrue(sql.getValue().contains("r.is_active = 'YES'"));
        assertTrue(sql.getValue().contains(
                "i.document_master_request_item_code = :documentRequestItemCode"));
        assertTrue(sql.getValue().contains("r.mobile_user_uuid = :mobileUserUuid"));
        assertTrue(sql.getValue().contains("FOR UPDATE"));
        assertEquals("260700001", parameters.getValue().getValue("requestNo"));
        assertEquals("MRI002", parameters.getValue().getValue("documentRequestItemCode"));
        assertEquals("user-uuid", parameters.getValue().getValue("mobileUserUuid"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void findsOwnedItemByRequestNumberAndDocumentItemCodeWithoutLock() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList(new RenewalRequestItemEntity()));

        repository.findOwnedRequestItem("260700001", "MRI002", "user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).query(sql.capture(), parameters.capture(), any(RowMapper.class));
        assertTrue(sql.getValue().contains("r.request_no = :requestNo"));
        assertTrue(sql.getValue().contains(
                "i.document_master_request_item_code = :documentRequestItemCode"));
        assertTrue(sql.getValue().contains("r.mobile_user_uuid = :mobileUserUuid"));
        assertTrue(sql.getValue().contains("m_document_request_items i"));
        assertTrue(!sql.getValue().contains("FOR UPDATE"));
        assertEquals("260700001", parameters.getValue().getValue("requestNo"));
        assertEquals("MRI002", parameters.getValue().getValue("documentRequestItemCode"));
        assertEquals("user-uuid", parameters.getValue().getValue("mobileUserUuid"));
    }

    @Test
    void resetsOnlyTheCorrectedFixItemAndAppendsSuccessOnce() {
        when(template.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);
        assertTrue(repository.resetCorrectedItemForReview("request-id", "item-id"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).update(sql.capture(), params.capture());
        assertEquals("(อัพโหลดใหม่สำเร็จ)", params.getValue().getValue("suffix"));
        assertTrue(sql.getValue().contains("approve_status = 'PENDING'"));
        assertTrue(sql.getValue().contains("RTRIM(note) LIKE CONCAT('%', :suffix)"));
        assertTrue(sql.getValue().contains("CONCAT_WS(' ', NULLIF(RTRIM(note), ''), :suffix)"));
        assertTrue(sql.getValue().contains("i.request_id = :requestId AND i.id = :itemId"));
        assertTrue(sql.getValue().contains("i.approve_status = 'FIX'"));
        assertTrue(sql.getValue().contains("f.request_item_id = i.id"));
        assertTrue(sql.getValue().contains("f.is_updated = 1"));
        assertTrue(sql.getValue().contains("f.check_result <> 'fix'"));
    }

    @Test
    void correctionCompletenessRequiresUpdatedValidRequestScopedFilesRegardlessOfStorageScope() {
        when(template.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        repository.countIncompleteCorrectedFixItems("request-id", "user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template).queryForObject(sql.capture(), any(MapSqlParameterSource.class), eq(Integer.class));
        assertTrue(sql.getValue().contains("i.approve_status = 'FIX'"));
        assertTrue(sql.getValue().contains("f.is_updated = 1"));
        assertTrue(sql.getValue().contains("f.check_result <> 'fix'"));
        assertTrue(sql.getValue().contains("f.slot_code IN ('FRONT','BACK')"));
        assertTrue(sql.getValue().contains("f.slot_code = 'MAIN'"));
        assertTrue(sql.getValue().contains("f.document_type = 'PASSPORT'"));
        assertTrue(sql.getValue().contains("f.request_item_id = i.id"));
        assertTrue(sql.getValue().contains("m_document_request_item_files f"));
        assertTrue(!sql.getValue().contains("m_document_profile_request_item"));
        assertTrue(!sql.getValue().contains("m.storage_scope"));
    }

    @Test
    void requestScopedPaymentReadinessRequiresPerRequestFiles() {
        when(template.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        repository.countIncompleteRequestScopedItems("request-id");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template).queryForObject(sql.capture(), any(MapSqlParameterSource.class), eq(Integer.class));
        assertTrue(sql.getValue().contains("m.storage_scope = 'REQUEST'"));
        assertTrue(sql.getValue().contains("m_document_request_item_files f"));
        assertTrue(sql.getValue().contains("f.slot_code IN ('FRONT','BACK')"));
        assertTrue(sql.getValue().contains("f.slot_code = 'MAIN'"));
        assertTrue(sql.getValue().contains("f.document_type = 'PASSPORT'"));
        assertTrue(sql.getValue().contains("f.document_type = 'GENERAL'"));
    }

    @Test
    void updatesRequestMobileNumberByActiveRequestId() {
        when(template.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        repository.updateRequestMobileNumber("request-id", "0821549970");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).update(sql.capture(), parameters.capture());
        assertTrue(sql.getValue().contains("UPDATE m_document_request"));
        assertTrue(sql.getValue().contains("mobile_number = :mobileNumber"));
        assertTrue(sql.getValue().contains("id = :requestId"));
        assertTrue(sql.getValue().contains("is_active = 'YES'"));
        assertEquals("request-id", parameters.getValue().getValue("requestId"));
        assertEquals("0821549970", parameters.getValue().getValue("mobileNumber"));
    }

    @Test
    void updatesDeliveryAddressSnapshotMobileNumberByRequestAndOwner() {
        when(template.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        repository.updateDeliveryAddressMobileNumber("request-id", "user-uuid", "0821549970");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).update(sql.capture(), parameters.capture());
        assertTrue(sql.getValue().contains("UPDATE m_document_request_delivery_address"));
        assertTrue(sql.getValue().contains("mobile_number = :mobileNumber"));
        assertTrue(sql.getValue().contains("request_id = :requestId"));
        assertTrue(sql.getValue().contains("mobile_user_uuid = :mobileUserUuid"));
        assertEquals("request-id", parameters.getValue().getValue("requestId"));
        assertEquals("user-uuid", parameters.getValue().getValue("mobileUserUuid"));
        assertEquals("0821549970", parameters.getValue().getValue("mobileNumber"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void timelineOwnershipLookupDoesNotLockAndRowsAreDeterministicallyOrdered() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList(new DocumentRenewalRequestEntity()))
                .thenReturn(Collections.<DocumentRenewalTransactionEntity>emptyList());

        repository.findOwnedRequestByNo("260700001", "user-uuid");
        repository.findOwnedTransactions("request-id", "user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template, times(2)).query(sql.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertTrue(sql.getAllValues().get(0).contains("r.request_no = :requestNo"));
        assertTrue(sql.getAllValues().get(0).contains("r.is_active = 'YES'"));
        assertTrue(!sql.getAllValues().get(0).contains("FOR UPDATE"));
        assertTrue(sql.getAllValues().get(1).contains("fs.document_mobile_status_name_th"));
        assertTrue(sql.getAllValues().get(1).contains("fs.document_mobile_status_name_en"));
        assertTrue(sql.getAllValues().get(1).contains("ts.document_mobile_status_name_th"));
        assertTrue(sql.getAllValues().get(1).contains("ts.document_mobile_status_name_en"));
        assertTrue(sql.getAllValues().get(1).contains("LEFT JOIN m_document_status fs"));
        assertTrue(sql.getAllValues().get(1).contains("LEFT JOIN m_document_status ts"));
        assertTrue(sql.getAllValues().get(1).contains("ORDER BY t.actioned_at, t.id"));
        assertTrue(!sql.getAllValues().get(1).contains("document_mobile_status_code"));
        assertTrue(!sql.getAllValues().get(1).contains("COALESCE"));
    }
}
