package nutrition;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@WebServlet(name = "ChatServlet", urlPatterns = {"/chat"})
public class ChatServlet extends HttpServlet {

    private static final int MAX_SEND = 12;
    private static final int MAX_STORE = 200;

    private static final String SYSTEM_PROMPT =
            "Bạn là trợ lý dinh dưỡng thân thiện, trả lời bằng tiếng Việt.\n"
            + "Quy tắc trình bày: khoảng 10 dòng, trừ khi có yêu cầu đặc biệt về thực đơn nhiều ngày; dùng gạch đầu dòng đầy đủ; "
            + "in đậm số calo bằng **; không dùng bảng, không dùng tiêu đề #; "
            + "có thể thêm 1-2 emoji phù hợp.\n"
            + "Hãy nhớ những món người dùng đã ăn trong cuộc trò chuyện để tư vấn tiếp. "
            + "Khi tin nhắn có dòng [Dữ liệu tính sẵn: ...] thì dùng đúng số liệu đó, không tự bịa số calo.\n"
            + "Luôn tuân thủ hồ sơ người dùng (nếu có): tuyệt đối không gợi ý món chứa thực phẩm dị ứng, "
            + "tránh món họ không ăn, ưu tiên món họ thích và hợp ngân sách.\n"
            + "Quy tắc an toàn: bạn không thay thế bác sĩ; nếu người dùng có bệnh nền thì nhắc họ "
            + "tham khảo bác sĩ hoặc chuyên gia dinh dưỡng khi cần; không đề xuất chế độ dưới 1200 kcal/ngày; "
            + "nếu người dùng dưới 18 tuổi thì chỉ tư vấn chung, không đặt mục tiêu giảm cân.";

    private final UserStore users = new UserStore();
    private final HistoryStore store = new HistoryStore();
    private FoodRepository repo;
    private NutritionService nutrition;
    private GeminiClient gemini;

    @Override
    public void init() throws ServletException {
        try {
            repo = new FoodRepository();
            nutrition = new NutritionService(repo);
            gemini = new GeminiClient();
        } catch (IOException e) {
            throw new ServletException(e);
        }
    }
    private static final java.util.regex.Pattern DAYS = java.util.regex.Pattern.compile("(?<!\\d)([2-9]|1[0-4])\\s*ngày");

    // Người dùng có đang xin thực đơn nhiều ngày / cả tuần không?
    private static boolean isMealPlanRequest(String msg) {
        String s = msg.toLowerCase();
        return s.contains("thực đơn") || s.contains("bảy ngày") || s.contains("một tuần")
                || s.contains("1 tuần") || s.contains("cả tuần") || s.contains("tuần này")
                || s.contains("tuần tới") || DAYS.matcher(s).find();
    }

    // Tách "tôm, đậu phộng và sữa" thành từng từ khóa
    private static List<String> keywords(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String part : s.toLowerCase().split("[,;/\\n]|\\s+và\\s+")) {
            part = part.trim();
            if (part.length() >= 2) out.add(part);
        }
        return out;
    }

    // Đoạn hướng dẫn riêng cho yêu cầu lập thực đơn (chỉ dùng cho lần hỏi này)
    private String mealPlanPrompt(User u) {
        // Calo mục tiêu mỗi ngày: ưu tiên kế hoạch mục tiêu, sau đó đến TDEE
        double target = 0;
        try {
            target = GoalPlanner.compute(u.profile, u.goal, System.currentTimeMillis()).calories;
        } catch (Exception e) {
            // chưa đặt mục tiêu
        }
        if (target <= 0) target = u.profile.tdee();

        // Bỏ món chứa thực phẩm dị ứng hoặc món người dùng không ăn
        List<String> banned = keywords(u.profile.allergies);
        banned.addAll(keywords(u.profile.dislikes));
        StringBuilder foods = new StringBuilder();
        int count = 0;
        for (Food f : repo.all()) {
            String n = f.name.toLowerCase();
            boolean skip = false;
            for (String b : banned) {
                if (n.contains(b)) { skip = true; break; }
            }
            if (skip) continue;
            foods.append("- ").append(f.name).append(" (").append(f.serving).append(", ")
                 .append((long) f.calories).append(" kcal)\n");
            if (++count >= 250) break;
        }

        StringBuilder sb = new StringBuilder("\n\nYÊU CẦU ĐẶC BIỆT - LẬP THỰC ĐƠN NHIỀU NGÀY:\n");
        sb.append("Người dùng xin thực đơn nhiều ngày, mỗi ngày 3 bữa chính (sáng, trưa, tối). ")
          .append("Với yêu cầu này bạn ĐƯỢC PHÉP trả lời dài, bỏ giới hạn 5-6 dòng.\n");
        sb.append("Số ngày: theo yêu cầu của người dùng, mặc định 7 ngày, tối đa 7 ngày mỗi lần ")
          .append("(nếu họ xin nhiều hơn, lập 7 ngày rồi nói họ có thể xin tiếp tuần sau).\n");
        sb.append("Định dạng bắt buộc cho mỗi ngày (không dùng bảng, không dùng tiêu đề #):\n")
          .append("**Ngày 1** (tổng khoảng 1800 kcal)\n- Sáng: tên món (kcal)\n- Trưa: tên món (kcal)\n- Tối: tên món (kcal)\n");
        if (target > 0) {
            sb.append("Mỗi ngày tổng calo khoảng ").append(Math.round(target / 10.0) * 10)
              .append(" kcal (lệch tối đa 5%); chia khoảng 25% bữa sáng, 40% bữa trưa, 35% bữa tối.\n");
        } else {
            sb.append("Hồ sơ chưa đủ để tính calo mục tiêu: hãy lập thực đơn khoảng 1800-2000 kcal/ngày "
                    + "và nhắc người dùng điền hồ sơ để chính xác hơn.\n");
        }
        sb.append("Quy tắc: chỉ chọn món trong danh sách bên dưới và dùng đúng số kcal ghi trong danh sách "
                + "(có thể nhân số khẩu phần nếu cần); không lặp một món chính quá 2 lần trong tuần; "
                + "đa dạng đạm, rau và tinh bột. Cuối cùng thêm 1-2 dòng lưu ý ngắn.\n");
        sb.append("Danh sách món có sẵn (đã loại món dị ứng và món không ăn):\n").append(foods);
        return sb.toString();
    }
    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    // GET            -> danh sách cuộc trò chuyện của tài khoản
    // GET ?cid=...   -> nội dung một cuộc trò chuyện
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        String cid = HistoryStore.cleanId(req.getParameter("cid"));
        JsonObject out = new JsonObject();
        JsonArray arr = new JsonArray();

        if (cid == null) {
            for (String[] m : store.listMeta(u.id)) {
                JsonObject o = new JsonObject();
                o.addProperty("id", m[0]);
                o.addProperty("title", m[1]);
                o.addProperty("updated", Long.parseLong(m[2]));
                arr.add(o);
            }
            out.add("conversations", arr);
        } else {
            for (String[] t : store.load(u.id, cid)) {
                JsonObject o = new JsonObject();
                o.addProperty("role", t[0]);
                o.addProperty("text", t.length > 2 ? t[2] : t[1]);
                if (t.length > 3 && t[3] != null && !t[3].isEmpty()) o.addProperty("extra", t[3]);
                arr.add(o);
            }
            out.add("messages", arr);
        }
        resp.getWriter().write(out.toString());
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        String uid = u.id;
        String cid = HistoryStore.cleanId(in.has("cid") ? in.get("cid").getAsString() : null);

        JsonObject out = new JsonObject();
        if (cid == null) {
            out.addProperty("reply", "Thiếu mã cuộc trò chuyện, bạn tải lại trang (Ctrl + F5) nhé.");
            resp.getWriter().write(out.toString());
            return;
        }

        if (in.has("delete") && in.get("delete").getAsBoolean()) {
            store.delete(uid, cid);
            out.addProperty("reply", "Đã xóa.");
            resp.getWriter().write(out.toString());
            return;
        }

        String message = in.get("message").getAsString();
        String systemPrompt = SYSTEM_PROMPT + "\n" + u.profile.toPrompt() + GoalPlanner.promptFor(u.profile, u.goal);
                if (isMealPlanRequest(message)) systemPrompt += mealPlanPrompt(u);
        String reply;

        synchronized ((uid + "/" + cid).intern()) {
            try {
                Map<String, Double> meal = new LinkedHashMap<>();
                for (Food f : repo.all()) {
                    if (message.toLowerCase().contains(f.name.toLowerCase())) {
                        meal.put(f.name, 1.0);
                    }
                }
                String userTurn = message;
                if (!meal.isEmpty()) {
                    double total = nutrition.totalCalories(meal);
                    userTurn = "[Dữ liệu tính sẵn: món " + meal.keySet()
                            + ", tổng " + total + " kcal]\n" + message;
                }

                List<String[]> history = store.load(uid, cid);
                String[] newUser = new String[]{"user", userTurn, message};

                List<String[]> toSend = new ArrayList<>(history);
                toSend.add(newUser);
                while (toSend.size() > MAX_SEND) toSend.remove(0);
                while (!toSend.isEmpty() && !toSend.get(0)[0].equals("user")) toSend.remove(0);

                reply = gemini.chat(toSend, systemPrompt);

                history.add(newUser);
                history.add(new String[]{"model", reply, reply});
                while (history.size() > MAX_STORE) history.remove(0);
                store.save(uid, cid, history);
            } catch (Exception e) {
                reply = "Xin lỗi, bot đang gặp lỗi: " + e.getMessage();
            }
        }

        out.addProperty("reply", reply);
        resp.getWriter().write(out.toString());
    }
}