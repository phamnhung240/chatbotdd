package nutrition;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@WebServlet(name = "ProfileServlet", urlPatterns = {"/profile"})
public class ProfileServlet extends HttpServlet {

    private final UserStore users = new UserStore();

    private static String text(JsonObject in, String k) {
        String s = in.has(k) && !in.get(k).isJsonNull() ? in.get(k).getAsString() : "";
        s = s.replaceAll("[\\r\\n]+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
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

       private static JsonObject result(Profile p) {
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.add("profile", new Gson().toJsonTree(p));
        out.addProperty("bmi", Math.round(p.bmi() * 10) / 10.0);
        out.addProperty("bmiCategory", p.bmiCategory());
        out.addProperty("bmr", p.bmr());
        out.addProperty("tdee", p.tdee());
        out.addProperty("activityLabel", p.activityLabel());
        out.addProperty("activityFactor", p.activityFactor());
        out.addProperty("healthyMin", p.healthyMinKg());
        out.addProperty("healthyMax", p.healthyMaxKg());
        return out;
    }
    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }
        resp.getWriter().write(result(u.profile).toString());
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        Profile p = new Profile();
        p.age = (int) num(in, "age");
        p.gender = pick(in, "gender", "nam", "nu", "khac");
        p.heightCm = num(in, "heightCm");
        p.weightKg = num(in, "weightKg");
        p.activity = pick(in, "activity", "it", "vua", "nhieu", "vdv");
        p.likes = text(in, "likes");
        p.dislikes = text(in, "dislikes");
        p.budget = text(in, "budget");
        p.conditions = text(in, "conditions");
        p.allergies = text(in, "allergies");
        p.diet = text(in, "diet");

        String error = null;
        if (p.age != 0 && (p.age < 10 || p.age > 100)) error = "Tuổi cần nằm trong khoảng 10-100.";
        else if (p.heightCm != 0 && (p.heightCm < 100 || p.heightCm > 250)) error = "Chiều cao cần nằm trong khoảng 100-250 cm.";
        else if (p.weightKg != 0 && (p.weightKg < 20 || p.weightKg > 300)) error = "Cân nặng cần nằm trong khoảng 20-300 kg.";

        if (error != null) {
            JsonObject o = new JsonObject();
            o.addProperty("ok", false);
            o.addProperty("error", error);
            resp.getWriter().write(o.toString());
            return;
        }

        users.saveProfile(u.username, p);
        resp.getWriter().write(result(p).toString());
    }
}