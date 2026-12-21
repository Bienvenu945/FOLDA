package com.folda.launcher;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded Undo/Redo snapshot stack for Text & Code Studio.
 * Coalesces continuous typing bursts into logical chunks while recording
 * immediate checkpoints before programmatic transforms (Format, Replace, Sort).
 */
public final class TextUndoManager {
    public static final class Snapshot {
        public final String text;
        public final int selection;

        Snapshot(String text, int selection) {
            this.text = text;
            this.selection = selection;
        }
    }

    private static final int MAX_HISTORY = 50;
    private static final long COALESCE_WINDOW_MS = 900L;

    private final Deque<Snapshot> undoStack = new ArrayDeque<>();
    private final Deque<Snapshot> redoStack = new ArrayDeque<>();
    private Snapshot current = new Snapshot("", 0);
    private long lastEditMs = 0L;

    public void reset(String initialText, int selection) {
        undoStack.clear();
        redoStack.clear();
        current = new Snapshot(initialText == null ? "" : initialText, Math.max(0, selection));
        lastEditMs = 0L;
    }

    public void pushCheckpointNow(String text, int selection) {
        String safe = text == null ? "" : text;
        if (safe.equals(current.text)) return;
        pushUndo(current);
        redoStack.clear();
        current = new Snapshot(safe, Math.max(0, selection));
        lastEditMs = 0L;
    }

    public void onTextChanged(String newText, int selection, boolean boundaryChar) {
        String safe = newText == null ? "" : newText;
        if (safe.equals(current.text)) return;

        long now = System.currentTimeMillis();
        int lenDelta = Math.abs(safe.length() - current.text.length());
        boolean shouldSplit = undoStack.isEmpty()
                || lenDelta > 2
                || boundaryChar
                || (lastEditMs > 0L && (now - lastEditMs) > COALESCE_WINDOW_MS);

        if (shouldSplit) {
            pushUndo(current);
        }
        redoStack.clear();
        current = new Snapshot(safe, Math.max(0, selection));
        lastEditMs = now;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public Snapshot undo() {
        if (undoStack.isEmpty()) return null;
        redoStack.push(current);
        current = undoStack.pop();
        lastEditMs = 0L;
        return current;
    }

    public Snapshot redo() {
        if (redoStack.isEmpty()) return null;
        pushUndo(current);
        current = redoStack.pop();
        lastEditMs = 0L;
        return current;
    }

    private void pushUndo(Snapshot snap) {
        undoStack.push(snap);
        while (undoStack.size() > MAX_HISTORY) {
            undoStack.removeLast();
        }
    }
}
