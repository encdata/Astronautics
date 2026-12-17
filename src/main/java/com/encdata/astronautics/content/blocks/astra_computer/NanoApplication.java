package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraComputerApplication;
import com.encdata.astronautics.api.astra.AstraComputerApplicationContext;
import com.encdata.astronautics.api.astra.AstraComputerApplicationResult;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;

public final class NanoApplication implements AstraComputerApplication {
    private static final String PATH = "path";
    private static final String CONTENTS = "contents";
    private static final String CURSOR = "cursor";
    private static final String STATUS = "status";
    private static final int MAX_CONTENT_LENGTH = 1_048_576;

    @Override
    public String usage() {
        return "nano [file]";
    }

    @Override
    public AstraComputerApplicationResult open(AstraComputerApplicationContext context) throws IOException {
        if (context.arguments().size() > 1) throw new IOException("nano expected one file path");
        String path = context.arguments().isEmpty() ? ""
                : context.storage().normalizePath(context.arguments().getFirst(), context.workingDirectory());
        if (!path.isEmpty() && context.storage().exists(path, "/")
                && !context.storage().isRegularFile(path, "/")) {
            throw new IOException("nano not a regular file " + path);
        }
        CompoundTag state = new CompoundTag();
        state.putString(PATH, path);
        state.putString(CONTENTS, !path.isEmpty() && context.storage().exists(path, "/")
                ? context.storage().readText(path, "/") : "");
        state.putInt(CURSOR, 0);
        state.putString(STATUS, "");
        return AstraComputerApplicationResult.open(state);
    }

    @Override
    public AstraComputerApplicationResult handleInput(AstraComputerApplicationContext context, CompoundTag state,
                                                       String action, CompoundTag input) throws IOException {
        if (action.equals("close")) return AstraComputerApplicationResult.close(state);
        CompoundTag updated = state.copy();
        String contents = updated.getString(CONTENTS);
        int cursor = Math.clamp(updated.getInt(CURSOR), 0, contents.length());
        CompoundTag delta = new CompoundTag();
        delta.putString("action", action);

        switch (action) {
            case "insert" -> {
                String text = input.getString("text");
                if (text.isEmpty()) return AstraComputerApplicationResult.update(state, delta);
                int start = Math.clamp(input.contains("start") ? input.getInt("start") : cursor,
                        0, contents.length());
                int end = Math.clamp(input.contains("end") ? input.getInt("end") : cursor,
                        start, contents.length());
                if ((long) contents.length() - (end - start) + text.length() > MAX_CONTENT_LENGTH) {
                    throw new IOException("nano file is larger than 1 MiB");
                }
                delta.putInt("start", start);
                delta.putInt("end", end);
                contents = contents.substring(0, start) + text + contents.substring(end);
                cursor = start + text.length();
                delta.putString("text", text);
            }
            case "backspace", "delete" -> {
                int start = Math.clamp(input.contains("start") ? input.getInt("start") : cursor,
                        0, contents.length());
                int end = Math.clamp(input.contains("end") ? input.getInt("end") : cursor,
                        start, contents.length());
                if (end > start) {
                    contents = contents.substring(0, start) + contents.substring(end);
                    cursor = start;
                    delta.putInt("start", start);
                    delta.putInt("end", end);
                } else {
                    cursor = start;
                }
                if (end > start) break;
                if (action.equals("backspace") && cursor > 0) {
                    int oldCursor = cursor;
                    int deleteStart = Character.offsetByCodePoints(contents, cursor, -1);
                    contents = contents.substring(0, deleteStart) + contents.substring(cursor);
                    cursor = deleteStart;
                    delta.putInt("start", deleteStart);
                    delta.putInt("end", oldCursor);
                } else if (action.equals("delete") && cursor < contents.length()) {
                    int deleteEnd = Character.offsetByCodePoints(contents, cursor, 1);
                    contents = contents.substring(0, cursor) + contents.substring(deleteEnd);
                    delta.putInt("start", cursor);
                    delta.putInt("end", deleteEnd);
                } else {
                    return AstraComputerApplicationResult.update(state, delta);
                }
            }
            case "cursor" -> cursor = Math.clamp(input.getInt(CURSOR), 0, contents.length());
            case "save" -> {
                String requestedPath = input.getString(PATH);
                String savePath = requestedPath.isBlank()
                        ? updated.getString(PATH) : context.storage().normalizePath(requestedPath, "/");
                if (savePath.isEmpty()) throw new IOException("nano expects a file path");
                if (context.storage().exists(savePath, "/")
                        && !context.storage().isRegularFile(savePath, "/")) {
                    throw new IOException("nano not a regular file " + savePath);
                }
                contents = input.contains(CONTENTS) ? input.getString(CONTENTS) : contents;
                if (contents.length() > MAX_CONTENT_LENGTH) throw new IOException("nano file is larger than 1 MiB");
                updated.putString(PATH, savePath);
                updated.putString(CONTENTS, contents);
                context.storage().writeText(savePath, "/", contents, false);
                updated.putString(STATUS, "saved");
                delta.putString(CONTENTS, contents);
                delta.putString(PATH, savePath);
            }
            default -> { return AstraComputerApplicationResult.update(state, delta); }
        }

        updated.putString(CONTENTS, contents);
        updated.putInt(CURSOR, cursor);
        delta.putInt(CURSOR, cursor);
        if (action.equals("save")) delta.putString(STATUS, "saved");
        return AstraComputerApplicationResult.update(updated, delta);
    }
}
