package com.velan.production.integration.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder.BuildOutcome;
import com.velan.production.integration.internal.infrastructure.EcrRequestMapper;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.FailedParameterRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class EcrPayloadRoundTripTests {

    private final EcrExceptionPayloadBuilder builder = new EcrExceptionPayloadBuilder();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    private void assertRoundTripForDisposition(String disposition, String targetOrExtraOp) throws Exception {
        UUID id = UUID.randomUUID();
        ExceptionPayloadSourceRow row = new ExceptionPayloadSourceRow(
                id,
                UUID.randomUUID(),
                "ACTIVE",
                "EXECUTED",
                Instant.parse("2026-12-10T10:00:00Z"),
                disposition,
                "SC-2026-0099",
                "PO-9901",
                "Valve Cover",
                "SC-2026-0099-P005",
                "Drilling",
                targetOrExtraOp,
                "Ravi QC",
                "QC_FAIL",
                "Hole diameter out of spec",
                List.of(new FailedParameterRow(
                        "Hole Dia", "15.8", new BigDecimal("15.0"), new BigDecimal("15.5"), new BigDecimal("15.2"))));

        EcrExceptionPayload original = assertInstanceOf(BuildOutcome.Built.class, builder.build(row)).payload();
        String json = objectMapper.writeValueAsString(original);
        EcrExceptionPayload deserialized = objectMapper.readValue(json, EcrExceptionPayload.class);

        Map<String, Object> originalBody = EcrRequestMapper.toRmIntakeBody(original);
        Map<String, Object> roundTripBody = EcrRequestMapper.toRmIntakeBody(deserialized);
        assertEquals(originalBody, roundTripBody);
    }

    @Test
    void roundTripRejectAndRestartProducesIdenticalEcrRequestBody() throws Exception {
        assertRoundTripForDisposition("REJECT_AND_RESTART", null);
    }

    @Test
    void roundTripReturnToEarlierOperationProducesIdenticalEcrRequestBody() throws Exception {
        assertRoundTripForDisposition("RETURN_TO_EARLIER_OPERATION", "Rough Turning");
    }

    @Test
    void roundTripExtraProcessProducesIdenticalEcrRequestBody() throws Exception {
        assertRoundTripForDisposition("EXTRA_PROCESS", "Honing");
    }
}
