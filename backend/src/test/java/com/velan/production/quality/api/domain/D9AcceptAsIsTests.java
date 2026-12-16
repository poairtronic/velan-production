package com.velan.production.quality.api.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class D9AcceptAsIsTests {

    @Test
    void acceptAsIsDispositionExistsInEnum() {
        assertEquals(PmDispositionType.ACCEPT_AS_IS, PmDispositionType.valueOf("ACCEPT_AS_IS"));
    }
}
