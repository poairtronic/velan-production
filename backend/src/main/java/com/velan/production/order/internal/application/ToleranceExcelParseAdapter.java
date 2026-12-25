package com.velan.production.order.internal.application;

import com.velan.production.order.api.ToleranceExcelParsePort;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class ToleranceExcelParseAdapter implements ToleranceExcelParsePort {

    private final DynamicValuesExcelParser parser;

    public ToleranceExcelParseAdapter(DynamicValuesExcelParser parser) {
        this.parser = parser;
    }

    @Override
    public ParsedSheet parse(byte[] bytes, String originalFilename) {
        DynamicValuesExcelParser.ParseResult res = parser.parse(bytes, originalFilename);
        List<ParsedRow> rows = res.rows().stream()
                .map(r -> new ParsedRow(
                        r.rowNumber(),
                        r.productCode(),
                        r.operationCode(),
                        r.parameterName(),
                        r.minValue(),
                        r.maxValue(),
                        r.targetValue(),
                        r.errors().stream().map(e -> e.message()).toList()))
                .toList();
        List<String> fileErrors = res.errors().stream().map(e -> e.message()).toList();
        return new ParsedSheet(res.fileValid(), res.fileErrorCode(), res.fileErrorMessage(), rows, fileErrors);
    }
}
