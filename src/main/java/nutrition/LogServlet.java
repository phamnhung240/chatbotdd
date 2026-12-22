package nutrition;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@WebServlet(name = "LogServlet", urlPatterns = {"/log"})
public class LogServlet extends HttpServlet {

    private static final Gson GSON = new Gson();
    private final UserStore users = new UserStore();
    private final LogStore logs = new LogStore();
    private FoodRepository repo;

    @Override
    public void init() throws ServletException {
        try {
            repo = new FoodRepository();
        } catch (IOException e) {
            throw new ServletException(e);
        }
    }

    private static String text(JsonObject in, String k) {
        String s = in.has(k) && !in.get(k).isJsonNull() ? in.get(k).getAsString() : "";
        return s.replaceAll("[\\r\\n]+", " ").trim();
    }

    private static double num(JsonObject in, String k) {
        try {
            return in.get(k).getAsDouble();
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean flag(JsonObject in, String k) {
        try {
            return in.get(k).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private static String pick(JsonObject in, String k, String... allowed) {
        String s = text(in, k);
        for (String a : allowed) if (a.equals(s)) return s;
        return "";
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    // Tổng kết một ngày: món đã ăn, tổng dinh dưỡng, mục tiêu
    private JsonObject dayPayload(User u, String date) {
        LogStore.DayLog d = logs.load(u.id).days.get(date);
        if (d == null) d = new LogStore.DayLog();
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("date", date);
        out.add("day", GSON.toJsonTree(d));
        out.add("totals", GSON.toJsonTree(LogStore.totals(d)));
        out.add("targets", GSON.toJsonTree(LogStore.targetsFor(u)));
        return out;
    }

    // GET ?foods=1        -> danh sách món (để gợi ý khi gõ tên)
    // GET ?date=yyyy-MM-dd -> tổng kết ngày đó
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        if (req.getParameter("foods") != null) {
            JsonArray arr = new JsonArray();
            for (Food f : repo.all()) {
                JsonObject o = new JsonObject();
                o.addProperty("name", f.name);
                o.addProperty("serving", f.serving);
                o.addProperty("kcal", f.calories);
                o.addProperty("protein", f.protein);
                o.addProperty("carb", f.carb);
                o.addProperty("fat", f.fat);
                arr.add(o);
            }
            JsonObject out = new JsonObject();
            out.add("foods", arr);
            resp.getWriter().write(out.toString());
            return;
        }

        String date = LogStore.cleanDate(req.getParameter("date"));
        if (date == null) date = LocalDate.now().toString();
        resp.getWriter().write(dayPayload(u, date).toString());
    }

    // action = add | delete | water | weight
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        String action = text(in, "action");
        JsonObject out;

        try {
            String date = LogStore.cleanDate(text(in, "date"));
            if (date == null) throw new IllegalArgumentException("Ngày không hợp lệ.");

            if (action.equals("add")) {
                String meal = pick(in, "meal", "sang", "trua", "toi", "phu");
                String name = text(in, "name");
                if (name.isEmpty()) throw new IllegalArgumentException("Hãy nhập tên món.");
                if (name.length() > 80) name = name.substring(0, 80);
                double servings = num(in, "servings");
                if (servings <= 0) servings = 1;
                if (servings > 20) throw new IllegalArgumentException("Số khẩu phần tối đa là 20.");
                boolean manual = flag(in, "manual");   // true: dùng đúng số liệu người dùng nhập, không tra danh sách

                LogStore.Entry entry = new LogStore.Entry();
                entry.id = UUID.randomUUID().toString().substring(0, 8);
                entry.meal = meal.isEmpty() ? "phu" : meal;
                entry.servings = round1(servings);

                Food found = null;
                if (!manual) {
                    for (Food f : repo.all()) {
                        if (f.name.equalsIgnoreCase(name)) { found = f; break; }
                    }
                }
                if (found != null) {
                    entry.name = found.name;
                    entry.serving = found.serving;
                    entry.kcal = round1(found.calories * servings);
                    entry.protein = round1(found.protein * servings);
                    entry.carb = round1(found.carb * servings);
                    entry.fat = round1(found.fat * servings);
                } else {
                    double kcal = num(in, "kcal");   // calo cho 1 khẩu phần
                    if (kcal <= 0 || kcal > 5000) {
                        throw new IllegalArgumentException("Món này chưa có trong danh sách, hãy nhập calo cho 1 khẩu phần (1-5000 kcal).");
                    }
                    entry.name = name;
                    String serving = text(in, "serving");
                    entry.serving = serving.length() > 40 ? serving.substring(0, 40) : serving;
                    entry.kcal = round1(kcal * servings);
                    entry.protein = round1(Math.max(0, Math.min(1000, num(in, "protein"))) * servings);
                    entry.carb = round1(Math.max(0, Math.min(1000, num(in, "carb"))) * servings);
                    entry.fat = round1(Math.max(0, Math.min(1000, num(in, "fat"))) * servings);
                }
                logs.update(u.id, data -> data.days.computeIfAbsent(date, k -> new LogStore.DayLog()).entries.add(entry));

            } else if (action.equals("delete")) {
                String id = text(in, "id");
                logs.update(u.id, data -> {
                    LogStore.DayLog d = data.days.get(date);
                    if (d != null) d.entries.removeIf(en -> en.id.equals(id));
                });

            } else if (action.equals("water")) {
                boolean reset = flag(in, "reset");
                int delta = (int) num(in, "deltaMl");
                if (Math.abs(delta) > 2000) throw new IllegalArgumentException("Mỗi lần chỉ chỉnh tối đa 2000 ml.");
                logs.update(u.id, data -> {
                    LogStore.DayLog d = data.days.computeIfAbsent(date, k -> new LogStore.DayLog());
                    d.waterMl = reset ? 0 : Math.max(0, Math.min(10000, d.waterMl + delta));
                });

            } else if (action.equals("weight")) {
                double w = num(in, "weightKg");
                if (w != 0 && (w < 20 || w > 300)) {
                    throw new IllegalArgumentException("Cân nặng cần nằm trong khoảng 20-300 kg.");
                }
                logs.update(u.id, data -> {
                    LogStore.DayLog d = data.days.computeIfAbsent(date, k -> new LogStore.DayLog());
                    d.weightKg = round1(w);
                });
                // Nếu đây là lần cân gần nhất thì cập nhật luôn cân nặng trong hồ sơ
                if (w > 0) {
                    String latest = null;
                    for (Map.Entry<String, LogStore.DayLog> en : logs.load(u.id).days.entrySet()) {
                        if (en.getValue().weightKg > 0 && (latest == null || en.getKey().compareTo(latest) > 0)) {
                            latest = en.getKey();
                        }
                    }
                    if (date.equals(latest)) {
                        double wv = round1(w);
                        users.update(u.username, x -> x.profile.weightKg = wv);
                    }
                }

            } else {
                throw new IllegalArgumentException("Yêu cầu không hợp lệ.");
            }
            out = dayPayload(users.find(u.username), date);

        } catch (IllegalArgumentException e) {
            out = new JsonObject();
            out.addProperty("ok", false);
            out.addProperty("error", e.getMessage());
        }
        resp.getWriter().write(out.toString());
    }
}