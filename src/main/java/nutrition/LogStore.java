package nutrition;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

public class LogStore {
    // Lưu tại: C:\Users\<tên bạn>\nutrition_logs\<mã người dùng>.json
    private static final Path DIR = Paths.get(System.getProperty("user.home"), "nutrition_logs");
    private static final Gson GSON = new Gson();

    public static class Entry {
        public String id = "";
        public String meal = "phu";      // sang | trua | toi | phu
        public String name = "";
        public String serving = "";
        public double servings = 1;
        public double kcal, protein, carb, fat;   // tổng cho cả số khẩu phần
    }

    public static class DayLog {
        public List<Entry> entries = new ArrayList<>();
        public int waterMl;
        public double weightKg;

        boolean isEmpty() {
            return entries.isEmpty() && waterMl <= 0 && weightKg <= 0;
        }
    }

    public static class Data {
        public Map<String, DayLog> days = new TreeMap<>();
    }

    public static class Totals {
        public double kcal, protein, carb, fat;
    }

    public static class Targets {
        public double kcal, proteinG, carbG, fatG;
        public int waterMl = 2000;
        public String source = "none";   // mucTieu | tdee | none
    }

    public static Totals totals(DayLog d) {
        Totals t = new Totals();
        for (Entry e : d.entries) {
            t.kcal += e.kcal;
            t.protein += e.protein;
            t.carb += e.carb;
            t.fat += e.fat;
        }
        t.kcal = Math.round(t.kcal);
        t.protein = Math.round(t.protein);
        t.carb = Math.round(t.carb);
        t.fat = Math.round(t.fat);
        return t;
    }

    // Mục tiêu mỗi ngày: ưu tiên kế hoạch ở chức năng 3, nếu chưa có thì dùng TDEE (duy trì cân nặng)
    public static Targets targetsFor(User u) {
        Targets t = new Targets();
        GoalPlanner.Plan pl = null;
        try {
            pl = GoalPlanner.compute(u.profile, u.goal, System.currentTimeMillis());
            t.source = "mucTieu";
        } catch (Exception e) {
            try {
                Goal g = new Goal();
                g.type = "duytri";
                g.weeks = 4;
                pl = GoalPlanner.compute(u.profile, g, System.currentTimeMillis());
                t.source = "tdee";
            } catch (Exception e2) {
                // hồ sơ chưa đủ để tính
            }
        }
        if (pl != null) {
            t.kcal = pl.calories;
            t.proteinG = pl.proteinG;
            t.carbG = pl.carbG;
            t.fatG = pl.fatG;
        }
        double w = u.profile.weightKg;   // nước: khoảng 35 ml cho mỗi kg cân nặng
        if (w > 0) {
            t.waterMl = (int) Math.max(1500, Math.min(3500, Math.round(w * 35 / 50.0) * 50));
        }
        return t;
    }

    // Kiểm tra chuỗi ngày dạng yyyy-MM-dd; không hợp lệ thì trả về null
    public static String cleanDate(String s) {
        try {
            LocalDate d = LocalDate.parse(s == null ? "" : s.trim());
            LocalDate today = LocalDate.now();
            if (d.isAfter(today.plusDays(1)) || d.isBefore(today.minusDays(400))) return null;
            return d.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private Path file(String uid) {
        return DIR.resolve(uid + ".json");
    }

    public synchronized Data load(String uid) {
        try {
            Path f = file(uid);
            if (!Files.exists(f)) return new Data();
            Data d = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Data.class);
            return d != null && d.days != null ? d : new Data();
        } catch (Exception e) {
            return new Data();
        }
    }

    public synchronized void update(String uid, Consumer<Data> change) throws IOException {
        Data d = load(uid);
        change.accept(d);
        d.days.values().removeIf(DayLog::isEmpty);
        Files.createDirectories(DIR);
        Files.writeString(file(uid), GSON.toJson(d), StandardCharsets.UTF_8);
    }
}