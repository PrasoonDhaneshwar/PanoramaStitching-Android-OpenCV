package com.prasoon.panoramastitching;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DetailTest {
    private static final long GB = 1L << 30;

    @Test
    public void smallPhonesStayCareful() {
        assertEquals(0, Detail.choose(true, 6 * GB, 4 * GB));
        assertEquals(0, Detail.choose(false, 3 * GB, 2 * GB));
        assertEquals(0, Detail.choose(false, 8 * GB, GB / 2));
    }

    @Test
    public void bigPhonesGetMore() {
        assertEquals(1, Detail.choose(false, 4 * GB, 2 * GB));
        assertEquals(1, Detail.choose(false, 8 * GB, GB));
        assertEquals(2, Detail.choose(false, 6 * GB, 2 * GB));
    }
}
