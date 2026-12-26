package com.velan.production.vendor.api;

import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDto;
import java.util.List;

public final class RmReadDtos {

    private RmReadDtos() {
    }

    public record RmVendorsResponse(
            boolean available,
            String state,
            String message,
            int totalCount,
            List<RmVendorDto> items) {

        public RmVendorsResponse {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record RmDcsResponse(
            boolean available,
            String state,
            String message,
            int totalCount,
            List<RmDcDto> items) {

        public RmDcsResponse {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }
}
