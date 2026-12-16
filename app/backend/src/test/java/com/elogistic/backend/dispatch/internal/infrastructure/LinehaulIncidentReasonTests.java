package com.elogistic.backend.dispatch.internal.infrastructure;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LinehaulIncidentReasonTests {
    @Test void acceptsOnlyExplicitBoundedDeclarationsAndCountsUnicodeCodepoints(){
        assertTrue(JdbcLinehaulIncidentReports.reasonValid("A"));assertTrue(JdbcLinehaulIncidentReports.reasonValid("Báo trễ"));assertTrue(JdbcLinehaulIncidentReports.reasonValid("🚚".repeat(1000)));
        assertFalse(JdbcLinehaulIncidentReports.reasonValid(null));assertFalse(JdbcLinehaulIncidentReports.reasonValid(""));assertFalse(JdbcLinehaulIncidentReports.reasonValid("🚚".repeat(1001)));
        for(int c:new int[]{0,1,9,10,13,31,127,128,159})assertFalse(JdbcLinehaulIncidentReports.reasonValid("x"+String.valueOf((char)c)+"y"));
        for(int c:new int[]{32,160,0x1680,0x2007,0x2028,0x202F,0x3000,0xFEFF}){
            assertFalse(JdbcLinehaulIncidentReports.reasonValid(String.valueOf((char)c)+"x"));assertFalse(JdbcLinehaulIncidentReports.reasonValid("x"+String.valueOf((char)c)));
        }
    }
    @Test void globalCourierKeyCollisionMapsOnlyItsOwningUniqueIndex(){
        String message="ERROR: duplicate key value violates unique constraint \"linehaul_incident_courier_operation_key\"";
        var collision=new java.sql.SQLException(message+"\nDetail: synthetic original key", "23505");
        var receiptKey=new java.sql.SQLException("ERROR: duplicate key value violates unique constraint \"station_command_receipt_pkey\"","23505");
        org.junit.jupiter.api.Assertions.assertTrue(JdbcLinehaulPlanning.courierKeyCollision(receiptKey));
        org.junit.jupiter.api.Assertions.assertEquals(com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.IDEMPOTENCY_CONFLICT,JdbcLinehaulPlanning.translate(new org.springframework.dao.DuplicateKeyException("Synthetic same-site key",receiptKey)).code());
        org.junit.jupiter.api.Assertions.assertTrue(JdbcLinehaulPlanning.courierKeyCollision(collision));
        org.junit.jupiter.api.Assertions.assertEquals(com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.IDEMPOTENCY_CONFLICT,JdbcLinehaulPlanning.translate(new org.springframework.dao.DuplicateKeyException("Synthetic collision",collision)).code());
        for(var other:java.util.List.of(new java.sql.SQLException(message,"23514"),new java.sql.SQLException("ERROR: duplicate key value violates unique constraint \"unrelated_index\"","23505"))){
            org.junit.jupiter.api.Assertions.assertFalse(JdbcLinehaulPlanning.courierKeyCollision(other));
            org.junit.jupiter.api.Assertions.assertEquals(com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,JdbcLinehaulPlanning.translate(new org.springframework.dao.DataIntegrityViolationException("Synthetic unrelated failure",other)).code());
        }
    }
}
