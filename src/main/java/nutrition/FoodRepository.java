package nutrition;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class FoodRepository {
    private final List<Food> foods = new ArrayList<>();

    public FoodRepository() throws IOException {
        InputStream is = getClass().getResourceAsStream("/mon_an.csv");
        if (is == null) {
            throw new IOException("Không tìm thấy mon_an.csv trong src/main/resources");
        }
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            br.readLine(); // bỏ dòng tiêu đề
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> p = splitCsv(line);
                if (p.size() < 6) continue; // dòng thiếu cột thì bỏ qua
                try {
                    foods.add(new Food(
                            p.get(0).trim(),
                            p.get(1).trim(),
                            Double.parseDouble(p.get(2).trim()),
                            Double.parseDouble(p.get(3).trim()),
                            Double.parseDouble(p.get(4).trim()),
                            Double.parseDouble(p.get(5).trim()),
                            p.size() > 6 ? p.get(6).trim() : ""));
                } catch (NumberFormatException e) {
                    // dòng có số sai định dạng: bỏ qua
                }
            }
        }
    }

    // Tách dòng CSV, hiểu được dấu phẩy nằm trong ngoặc kép
    private List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    public List<Food> all() {
        return foods;
    }

    public Food findByName(String name) {
        for (Food f : foods) {
            if (f.name.equalsIgnoreCase(name.trim())) return f;
        }
        return null;
    }
}