package nutrition;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@WebServlet(name = "GoalServlet", urlPatterns = {"/goal"})
public class GoalServlet extends HttpServlet {

    private static final Gson GSON = new Gson();
    private final UserStore users = new UserStore();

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

    private static String pick(JsonObject in, String k, String... allowed) {
        String s = text(in, k);
        for (String a : allowed) if (a.equals(s)) return s;
        return "";
    }

    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    // Mục tiêu hiện tại + kế hoạch tính từ hồ sơ
    private static JsonObject payload(User u) {
        if (u.goal == null) u.goal = new Goal();
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.add("goal", GSON.toJsonTree(u.goal));
        boolean ready = u.profile.hasBasics() && u.profile.activityFactor() > 0;
        out.addProperty("hasProfile", ready);
        if (ready && u.goal.type != null && !u.goal.type.isEmpty()) {
            try {
                out.add("plan", GSON.toJsonTree(GoalPlanner.compute(u.profile, u.goal, System.currentTimeMillis())));
            } catch (IllegalArgumentException e) {
                out.addProperty("planError", e.getMessage());
            }
        }
        return out;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }
        resp.getWriter().write(payload(u).toString());
    }

    // action = set | clear | weight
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
            if (action.equals("set")) {
                Goal g = new Goal();
                g.type = pick(in, "type", "giam", "tang", "duytri");
                g.targetWeightKg = num(in, "targetWeightKg");
                g.unit = pick(in, "unit", "tuan", "thang");
                if (g.unit.isEmpty()) g.unit = "tuan";
                int value = (int) num(in, "value");
                g.weeks = g.unit.equals("thang") ? value * 4 : value;   // 1 tháng = 4 tuần
                g.startWeightKg = u.profile.weightKg;
                g.startDate = System.currentTimeMillis();

                GoalPlanner.compute(u.profile, g, g.startDate);          // không hợp lệ thì ném lỗi, không lưu
                users.update(u.username, x -> x.goal = g);
                out = payload(users.find(u.username));

            } else if (action.equals("clear")) {
                users.update(u.username, x -> x.goal = new Goal());
                out = payload(users.find(u.username));

            } else if (action.equals("weight")) {
                double w = num(in, "weightKg");
                if (w < 20 || w > 300) {
                    throw new IllegalArgumentException("Cân nặng cần nằm trong khoảng 20-300 kg.");
                }
                users.update(u.username, x -> x.profile.weightKg = w);
                out = payload(users.find(u.username));

            } else {
                throw new IllegalArgumentException("Yêu cầu không hợp lệ.");
            }
        } catch (IllegalArgumentException e) {
            out = new JsonObject();
            out.addProperty("ok", false);
            out.addProperty("error", e.getMessage());
        }
        resp.getWriter().write(out.toString());
    }
}