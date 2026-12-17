package com.prasoon.panoramastitching;

import java.util.List;

/** Turns overlap measurements into what the camera screen shows. Free of Android code for tests. */
final class GuideLogic {
    enum State { FIRST, TAKEN, KEEP, BACK, GOOD, UNSURE }

    enum Direction {
        RIGHT(1, 0, 0), DOWN(0, 1, 90), LEFT(-1, 0, 180), UP(0, -1, 270);

        final int x, y, degrees;

        Direction(int x, int y, int degrees) {
            this.x = x;
            this.y = y;
            this.degrees = degrees;
        }

        Direction opposite() {
            return values()[(ordinal() + 2) % 4];
        }

        static Direction of(float dx, float dy) {
            if (Math.abs(dx) >= Math.abs(dy)) {
                return dx >= 0 ? RIGHT : LEFT;
            }
            return dy >= 0 ? DOWN : UP;
        }
    }

    // Shifts as a fraction of the picture's width or height. Green is 20 to 80 % overlap.
    static final float NOT_MOVED = 0.12f;
    static final float GOOD_FROM = 0.20f;
    static final float GOOD_TO = 0.80f;
    static final int MIN_FEATURES = 40;
    // The faded edge of a neighbour is drawn this wide: lining the scene up with it gives this overlap
    static final float TARGET_OVERLAP = 0.4f;

    /** Where a photo sits on the grid. */
    static final class Cell {
        final int col, row;

        Cell(int col, int row) {
            this.col = col;
            this.row = row;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Cell && ((Cell) other).col == col && ((Cell) other).row == row;
        }

        @Override
        public int hashCode() {
            return col * 8191 + row;
        }

        @Override
        public String toString() {
            return "(" + col + "," + row + ")";
        }
    }

    static final class Reading {
        final State state;
        final Direction direction;
        final int referenceId;   // the photo measured against, or -1
        final float dx, dy;

        Reading(State state, Direction direction, int referenceId, float dx, float dy) {
            this.state = state;
            this.direction = direction;
            this.referenceId = referenceId;
            this.dx = dx;
            this.dy = dy;
        }

        boolean sameLook(Reading other) {
            return other != null && state == other.state && direction == other.direction;
        }
    }

    /** Photos blur and the green window slips past above this, in frame widths per second. */
    static final float TOO_FAST = 0.6f;

    /**
     * How fast the view is moving across the same photo, in frame widths per second,
     * or -1 when the two readings cannot be compared.
     */
    static float speed(Reading before, Reading now, long millis) {
        if (before == null || now == null || millis <= 0 || before.referenceId < 0
                || before.referenceId != now.referenceId
                || before.state == State.UNSURE || now.state == State.UNSURE) {
            return -1;
        }
        float moved = (float) Math.hypot(now.dx - before.dx, now.dy - before.dy);
        return moved * 1000f / millis;
    }

    private GuideLogic() {
    }

    /**
     * @param match what {@link OverlapGuide#match} returned
     * @param photos how many photos have been taken
     * @param previous the last reading, used when the view loses touch with all photos
     */
    static Reading read(float[] match, int photos, Reading previous) {
        if (photos == 0) {
            return new Reading(State.FIRST, null, -1, 0, 0);
        }
        int best = -1;
        float bestOverlap = -1;
        for (int i = 1; i + 3 < match.length; i += 4) {
            float overlap = (1 - Math.min(1, Math.abs(match[i + 1])))
                    * (1 - Math.min(1, Math.abs(match[i + 2])));
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                best = i;
            }
        }
        if (best < 0) {
            // Lost after moving far: keep pointing back. A blank or new scene cannot be judged.
            boolean wasFar = previous != null && previous.referenceId >= 0
                    && Math.max(Math.abs(previous.dx), Math.abs(previous.dy)) > 0.7f;
            if (wasFar && match.length > 0 && match[0] >= MIN_FEATURES) {
                return new Reading(State.BACK, Direction.of(previous.dx, previous.dy).opposite(),
                        previous.referenceId, previous.dx, previous.dy);
            }
            return new Reading(State.UNSURE, null, -1, 0, 0);
        }
        int id = (int) match[best];
        float dx = match[best + 1], dy = match[best + 2];
        float shift = Math.max(Math.abs(dx), Math.abs(dy));
        Direction moving = Direction.of(dx, dy);
        if (shift < NOT_MOVED) {
            return new Reading(State.TAKEN, null, id, dx, dy);
        }
        if (shift < GOOD_FROM) {
            return new Reading(State.KEEP, moving, id, dx, dy);
        }
        if (shift <= GOOD_TO) {
            return new Reading(State.GOOD, moving, id, dx, dy);
        }
        return new Reading(State.BACK, moving.opposite(), id, dx, dy);
    }

    /** The cell next to {@code from} in the direction of this offset. */
    static Cell neighbour(Cell from, float dx, float dy) {
        int stepX = Math.abs(dx) > 0.3f ? (int) Math.signum(dx) : 0;
        int stepY = Math.abs(dy) > 0.3f ? (int) Math.signum(dy) : 0;
        if (stepX == 0 && stepY == 0) {
            Direction main = Direction.of(dx, dy);
            stepX = main.x;
            stepY = main.y;
        }
        return new Cell(from.col + stepX, from.row + stepY);
    }

    /** The free cell for a photo taken at this offset from the photo in {@code from}. */
    static Cell cellFor(Cell from, float dx, float dy, List<Cell> taken) {
        Direction main = Direction.of(dx, dy);
        Cell cell = neighbour(from, dx, dy);
        while (taken.contains(cell)) {
            cell = new Cell(cell.col + main.x, cell.row + main.y);
        }
        return cell;
    }
}
