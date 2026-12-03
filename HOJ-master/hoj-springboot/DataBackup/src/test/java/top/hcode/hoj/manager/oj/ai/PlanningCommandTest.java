package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import top.hcode.hoj.common.exception.ObjectiveException;
import java.time.LocalDate;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class PlanningCommandTest {
    ObjectMapper json=new ObjectMapper();
    LocalDate today=LocalDate.parse("2026-11-30");
    ObjectNode create() {
        ObjectNode n=json.createObjectNode().put("operation","CREATE").put("minutes",30).put("topic","图论");
        n.putArray("dates").add("2026-12-02").add("2026-12-01"); return n;
    }
    @Test void normalizesBudgetWithoutInventingDates() {
        assertEquals(Arrays.asList("2026-12-01","2026-12-02"),PlanningCommand.parse(create(),today).dates);
        ObjectNode n=create(); n.remove("minutes"); assertThrows(ObjectiveException.class,()->PlanningCommand.parse(n,today));
        ObjectNode missing=create(); missing.remove("dates");
        assertThrows(ObjectiveException.class,()->PlanningCommand.parse(missing,today));
    }
    @Test void rejectsIdentitiesAndDuplicateDays() {
        ObjectNode n=create().put("uid","bob"); assertThrows(ObjectiveException.class,()->PlanningCommand.parse(n,today));
        ObjectNode days=create(); days.withArray("dates").add("2026-12-01");
        assertThrows(ObjectiveException.class,()->PlanningCommand.parse(days,today));
    }
}
