package ditto.ide.java.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A text's lines, between its offsets and the protocol's positions (UTF-16 units, as Java's strings are). */
final class Lines {
    private final List<Integer> starts = new ArrayList<>();
    private final int length;

    Lines(String text) {
        starts.add(0);
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') starts.add(i + 1);
        length = text.length();
    }

    int offset(int line, int column) {
        return line >= starts.size() ? length : Math.min(length, starts.get(line) + column);
    }

    private Map<String, Object> position(int offset) {
        int low = 0;
        int high = starts.size() - 1;
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (starts.get(middle) <= offset) low = middle;
            else high = middle - 1;
        }
        return Json.object("line", low, "character", offset - starts.get(low));
    }

    Map<String, Object> range(int from, int to) {
        return Json.object("start", position(from), "end", position(to));
    }
}
