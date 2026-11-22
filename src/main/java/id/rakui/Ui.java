package id.rakui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Model UI hasil parse code/*.yml. */
public final class Ui {
    public static final double CW = 1600, CH = 900;

    public String name;
    public String title = "";
    public Map<String, List<Object>> on = Map.of();
    public List<El> elements = new ArrayList<>();
    public Map<String, Object> bedrock = Map.of();
    public final Set<String> colors = new LinkedHashSet<>();
    public final Set<String> textures = new LinkedHashSet<>();

    public static final class El {
        public String id;
        public String type;
        public String image = "";
        public String hover = "";
        public String click = "";
        public String text = "";
        public String label = "";
        public String item = "";
        public String model = "";
        public String value = "";
        public String max = "";
        public String color = "";
        public String bgColor = "";
        public String source = "static";
        public String amount = "1";
        public double x, y, w = 100, h = 100, textSize = 1.0;
        public int z, frameTicks = 4, rows = 5;
        public double rowH = 80;
        public List<String> frames = new ArrayList<>();
        public List<String> items = new ArrayList<>();
        public Map<String, List<Object>> on = Map.of();

        public boolean clickable() {
            return on.containsKey("left") || on.containsKey("right") || on.containsKey("hover")
                    || type.equals("button") || type.equals("list");
        }
    }

    public static final class Issue {
        public final int line;
        public final boolean error;
        public final String msg;

        public Issue(int line, boolean error, String msg) {
            this.line = line;
            this.error = error;
            this.msg = msg;
        }

        @Override
        public String toString() {
            return (error ? "ERROR" : "WARN") + " baris " + line + ": " + msg;
        }
    }
}
