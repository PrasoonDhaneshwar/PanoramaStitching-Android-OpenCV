package com.prasoon.panoramastitching;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.prasoon.panoramastitching.GuideLogic.Cell;
import com.prasoon.panoramastitching.GuideLogic.Direction;
import com.prasoon.panoramastitching.GuideLogic.Reading;
import com.prasoon.panoramastitching.GuideLogic.State;

import org.junit.Test;

import java.util.Arrays;

public class GuideLogicTest {

    /** A camera frame that matches one photo (id 7) at this offset. */
    private static Reading at(float dx, float dy) {
        return GuideLogic.read(new float[]{500, 7, dx, dy, 60}, 1, null);
    }

    @Test
    public void speedIsFrameWidthsPerSecond() {
        // half a frame in half a second
        assertEquals(1f, GuideLogic.speed(at(0.2f, 0), at(0.7f, 0), 500), 0.001f);
        // a slow, steady sweep stays under the limit
        assertEquals(true, GuideLogic.speed(at(0.2f, 0), at(0.35f, 0), 500) < GuideLogic.TOO_FAST);
        assertEquals(true, GuideLogic.speed(at(0.2f, 0), at(0.7f, 0), 500) > GuideLogic.TOO_FAST);
    }

    @Test
    public void speedNeedsTwoComparableReadings() {
        assertEquals(-1f, GuideLogic.speed(null, at(0.2f, 0), 500), 0);
        assertEquals(-1f, GuideLogic.speed(at(0.2f, 0), at(0.3f, 0), 0), 0);
        Reading blank = GuideLogic.read(new float[]{5}, 1, null);
        assertEquals(-1f, GuideLogic.speed(at(0.2f, 0), blank, 500), 0);
    }

    @Test
    public void beforeTheFirstPhoto() {
        assertEquals(State.FIRST, GuideLogic.read(new float[]{500}, 0, null).state);
    }

    @Test
    public void statesAlongASweepToTheRight() {
        assertEquals(State.TAKEN, at(0.05f, 0).state);
        assertEquals(State.KEEP, at(0.15f, 0).state);
        assertEquals(Direction.RIGHT, at(0.15f, 0).direction);
        assertEquals(State.GOOD, at(0.25f, 0).state);
        assertEquals(State.GOOD, at(0.4f, 0).state);
        assertEquals(State.GOOD, at(0.65f, 0).state);
        assertEquals(State.BACK, at(0.9f, 0).state);
        assertEquals(Direction.LEFT, at(0.9f, 0).direction);
    }

    @Test
    public void worksUpAndDownToo() {
        assertEquals(Direction.UP, at(0.1f, -0.65f).direction);
        assertEquals(Direction.DOWN, at(0, 0.3f).direction);
    }

    @Test
    public void measuresAgainstTheNearestPhoto() {
        Reading reading = GuideLogic.read(new float[]{500, 1, 1.2f, 0, 20, 2, 0.6f, 0, 40}, 2, null);
        assertEquals(2, reading.referenceId);
        assertEquals(State.GOOD, reading.state);
    }

    @Test
    public void losingAllPhotosAfterGoingFarPointsBack() {
        Reading lost = GuideLogic.read(new float[]{500}, 1, at(0.9f, 0));
        assertEquals(State.BACK, lost.state);
        assertEquals(Direction.LEFT, lost.direction);
    }

    @Test
    public void aBlankViewCannotBeJudged() {
        Reading blank = GuideLogic.read(new float[]{5}, 1, at(0.9f, 0));
        assertEquals(State.UNSURE, blank.state);
        assertNull(blank.direction);
        assertEquals(State.UNSURE, GuideLogic.read(new float[]{500}, 1, at(0.3f, 0)).state);
    }

    @Test
    public void photosFillAGrid() {
        Cell start = new Cell(0, 0);
        assertEquals(new Cell(1, 0), GuideLogic.cellFor(start, 0.65f, 0.05f, Arrays.asList(start)));
        assertEquals(new Cell(0, -1), GuideLogic.cellFor(start, 0, -0.65f, Arrays.asList(start)));
        // a second photo in the same direction goes one further
        assertEquals(new Cell(2, 0),
                GuideLogic.cellFor(start, 0.65f, 0, Arrays.asList(start, new Cell(1, 0))));
    }
}
