package com.jcbbooking;

import com.jcbbooking.controller.VehicleMasterController;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VehicleMasterRemovalTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final VehicleMasterController controller = new VehicleMasterController(null, db);

    @Test void linkedModelIsArchived() {
        when(db.update(contains("archived_at = NOW()"), eq(6L))).thenReturn(1);
        assertEquals(200, controller.deleteModel(6L).getStatusCode().value());
        verify(db).update(contains("active = false"), eq(6L));
    }

    @Test void unusedModelIsDeletedOnce() {
        when(db.update(startsWith("DELETE FROM vehicle_models"), eq(6L), eq(6L), eq(6L), eq(6L))).thenReturn(1);
        assertEquals(200, controller.deleteModel(6L).getStatusCode().value());
        verify(db, never()).update(contains("archived_at = NOW()"), eq(6L));
    }

    @Test void missingModelReturnsNotFound() {
        assertEquals(404, controller.deleteModel(6L).getStatusCode().value());
    }

    @Test void negativeOrdersAreRejectedBeforeWriting() {
        for (String field : new String[]{"displayOrder", "display_order"}) {
            Map<String, Object> body = Map.of(field, -1);
            assertEquals(400, controller.createVehicleType(body).getStatusCode().value());
            assertEquals(400, controller.updateVehicleType(1L, body).getStatusCode().value());
            assertEquals(400, controller.createModel(body).getStatusCode().value());
            assertEquals(400, controller.updateModel(1L, body).getStatusCode().value());
            assertEquals(400, controller.createSubModel(body).getStatusCode().value());
            assertEquals(400, controller.updateSubModel(1L, body).getStatusCode().value());
        }
        verifyNoInteractions(db);
    }
}
