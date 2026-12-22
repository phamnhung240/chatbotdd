package nutrition;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@WebServlet(name = "VisionServlet", urlPatterns = {"/vision"})
public class VisionServlet extends HttpServlet {

    private static final int MAX_B64 = 6_000_000;   // khoảng 4,5 MB ảnh
    private static final int MAX_STORE = 200;

    private static final String SYSTEM =
            "Bạn là chuyên gia dinh dưỡng, giỏi nhận diện món ăn Việt Nam và món ăn quốc tế qua ảnh. "
            + "Hãy phân tích ảnh và trả về DUY NHẤT một đối tượng JSON, không kèm giải thích bên ngoài, theo cấu trúc: "
            + "{\"isFood\": true/false, \"summary\": \"1-2 câu mô tả bữa ăn bằng tiếng Việt\", "
            + "\"items\": [{\"clues\": \"các dấu hiệu nhìn thấy để xác định món\", \"name\": \"tên món bằng tiếng Việt\", "
            + "\"alternatives\": [\"tên món khác cũng có thể đúng\"], \"portion\": \"phần ăn nhìn thấy, ví dụ 1 tô, 150 g\", "
            + "\"ingredients\": [\"thành phần chính\"], \"kcal\": số, \"protein\": số, \"carb\": số, \"fat\": số, "
            + "\"confidence\": số từ 0 đến 1}], \"notes\": \"lưu ý ngắn nếu có\"}. "
            + "Hãy viết clues TRƯỚC khi đặt name: nêu những gì nhìn thấy như có sợi bánh hay hạt gạo nấu nhuyễn, "
            + "nước dùng trong hay sệt, loại thịt, loại rau, món ăn kèm. "
            + "Phân biệt kỹ các món nước dễ nhầm: phở (bánh phở dẹt, nước dùng trong), bún (sợi tròn), hủ tiếu, miến, mì, "
            + "cháo (gạo nấu nhuyễn, sệt, không có sợi), súp. Món ăn kèm như quẩy không đủ để kết luận đó là cháo. "
            + "alternatives: tối đa 2 phương án khác có khả năng đúng, để trống nếu bạn rất chắc chắn. "
            + "Quy tắc: ước lượng cho đúng phần ăn nhìn thấy trong ảnh (không phải mỗi 100 g); "
            + "kcal, protein, carb, fat là tổng cho cả phần đó, đơn vị kcal và gam; "
            + "tách riêng từng món khác nhau, tối đa 8 món; nếu không chắc về món hoặc kích thước phần thì giảm confidence "
            + "và nêu trong notes; nếu ảnh không có đồ ăn thì isFood=false và items=[]; không nhận xét về người trong ảnh.";

    private final UserStore users = new UserStore();
    private final HistoryStore store = new HistoryStore();
    private final GeminiClient gemini = new GeminiClient();
    private FoodRepository repo;

    @Override
    public void init() throws ServletException {
        try {
            repo = new FoodRepository();
        } catch (IOException e) {
            throw new ServletException(e);
        }
    }

    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    private static String str(JsonObject o, String k, int max) {
        try {
            String s = o.get(k).getAsString().replaceAll("\\s+", " ").trim();
            return s.length() > max ? s.substring(0, max) : s;
        } catch (Exception e) {
            return "";
        }
    }

    private static double num(JsonObject o, String k, double lo, double hi) {
        try {
            double v = o.get(k).getAsDouble();
            if (Double.isNaN(v)) return 0;
            return Math.max(lo, Math.min(hi, v));
        } catch (Exception e) {
            return 0;
        }
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static List<String> keywords(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String part : s.toLowerCase().split("[,;/\\n]|\\s+và\\s+")) {
            part = part.trim();
            if (part.length() >= 2) out.add(part);
        }
        return out;
    }

    // Prompt hệ thống: hướng dẫn chung + danh sách tên món trong dữ liệu + dị ứng của người dùng
    private String systemPrompt(User u) {
        StringBuilder sb = new StringBuilder(SYSTEM);
        StringBuilder names = new StringBuilder();
        int c = 0;
        for (Food f : repo.all()) {
            if (c++ >= 250) break;
            if (names.length() > 0) names.append("; ");
            names.append(f.name);
        }
        if (names.length() > 0) {
            sb.append(" Danh sách tên món trong cơ sở dữ liệu: ").append(names)
              .append(". Nếu món trong ảnh trùng hoặc rất giống một món trong danh sách, hãy dùng ĐÚNG tên đó; ")
              .append("nếu không có món phù hợp thì tự đặt tên tiếng Việt.");
        }
        if (u.profile.allergies != null && !u.profile.allergies.isEmpty()) {
            sb.append(" Người dùng dị ứng: ").append(u.profile.allergies)
              .append(". Nếu thấy hoặc nghi món có thể chứa các thực phẩm này, hãy ghi rõ trong notes.");
        }
        return sb.toString();
    }

    // Tìm món trong mon_an.csv có tên trùng hoặc nằm trong tên món nhận diện (ví dụ "Phở bò tái" -> "Phở bò")
    private Food match(String name) {
        String n = name.toLowerCase().trim();
        Food best = null;
        for (Food f : repo.all()) {
            String fn = f.name.toLowerCase();
            if (fn.equals(n)) return f;
            if (fn.length() >= 3 && n.contains(fn) && (best == null || fn.length() > best.name.length())) {
                best = f;
            }
        }
        return best;
    }

    // Gemini đôi khi bọc JSON trong ```json ... ```
    private static JsonObject parseJson(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int a = s.indexOf('\n');
            int b = s.lastIndexOf("```");
            if (a >= 0 && b > a) s = s.substring(a + 1, b).trim();
        }
        return JsonParser.parseString(s).getAsJsonObject();
    }

    // Làm sạch dữ liệu từ Gemini, thêm cảnh báo dị ứng và gợi ý số liệu từ mon_an.csv
    private JsonObject sanitize(JsonObject parsed, User u) {
        JsonArray itemsIn = parsed.has("items") && parsed.get("items").isJsonArray()
                ? parsed.getAsJsonArray("items") : new JsonArray();
        List<String> banned = keywords(u.profile.allergies);
        JsonArray items = new JsonArray();

        for (JsonElement el : itemsIn) {
            if (!el.isJsonObject() || items.size() >= 8) continue;
            JsonObject o = el.getAsJsonObject();
            String name = str(o, "name", 80);
            if (name.isEmpty()) continue;

            JsonObject it = new JsonObject();
            it.addProperty("name", name);
            it.addProperty("portion", str(o, "portion", 40));

            JsonArray alts = new JsonArray();
            if (o.has("alternatives") && o.get("alternatives").isJsonArray()) {
                for (JsonElement ae : o.getAsJsonArray("alternatives")) {
                    if (alts.size() >= 3) break;
                    try {
                        String s = ae.getAsString().replaceAll("\\s+", " ").trim();
                        if (s.isEmpty() || s.equalsIgnoreCase(name)) continue;
                        alts.add(s.length() > 60 ? s.substring(0, 60) : s);
                    } catch (Exception ex) {
                        // bỏ qua phần tử không hợp lệ
                    }
                }
            }
            it.add("alternatives", alts);

            JsonArray ing = new JsonArray();
            StringBuilder hay = new StringBuilder(name);
            if (o.has("ingredients") && o.get("ingredients").isJsonArray()) {
                for (JsonElement ie : o.getAsJsonArray("ingredients")) {
                    if (ing.size() >= 12) break;
                    String s;
                    try {
                        s = ie.getAsString().trim();
                    } catch (Exception ex) {
                        continue;
                    }
                    if (s.isEmpty()) continue;
                    if (s.length() > 40) s = s.substring(0, 40);
                    ing.add(s);
                    hay.append(' ').append(s);
                }
            }
            it.add("ingredients", ing);
            it.addProperty("kcal", round1(num(o, "kcal", 0, 5000)));
            it.addProperty("protein", round1(num(o, "protein", 0, 1000)));
            it.addProperty("carb", round1(num(o, "carb", 0, 1000)));
            it.addProperty("fat", round1(num(o, "fat", 0, 1000)));
            it.addProperty("confidence", num(o, "confidence", 0, 1));

            String h = hay.toString().toLowerCase();
            for (String b : banned) {
                if (h.contains(b)) {
                    it.addProperty("allergen", b);
                    break;
                }
            }

            Food m = match(name);
            if (m != null) {
                JsonObject db = new JsonObject();
                db.addProperty("name", m.name);
                db.addProperty("serving", m.serving);
                db.addProperty("kcal", m.calories);
                db.addProperty("protein", m.protein);
                db.addProperty("carb", m.carb);
                db.addProperty("fat", m.fat);
                it.add("db", db);
            }
            items.add(it);
        }

        JsonObject out = new JsonObject();
        out.addProperty("isFood", items.size() > 0);
        out.addProperty("summary", str(parsed, "summary", 300));
        out.addProperty("notes", str(parsed, "notes", 300));
        out.add("items", items);
        return out;
    }

    // Bản tóm tắt bằng chữ, lưu vào lịch sử chat để hỏi tiếp
    private static String buildReply(JsonObject r) {
        if (!r.get("isFood").getAsBoolean()) {
            return "Mình không thấy món ăn rõ ràng trong ảnh này. Bạn thử chụp gần hơn và đủ sáng nhé.";
        }
        StringBuilder sb = new StringBuilder("Mình nhận diện được trong ảnh:\n");
        StringBuilder warn = new StringBuilder();
        double total = 0;
        for (JsonElement el : r.getAsJsonArray("items")) {
            JsonObject it = el.getAsJsonObject();
            String name = it.get("name").getAsString();
            double kcal = it.get("kcal").getAsDouble();
            total += kcal;
            sb.append("- **").append(name).append("**");
            String portion = it.get("portion").getAsString();
            if (!portion.isEmpty()) sb.append(" (").append(portion).append(")");
            sb.append(": khoảng **").append(Math.round(kcal)).append(" kcal** (đạm ")
              .append(Math.round(it.get("protein").getAsDouble())).append(" g, carb ")
              .append(Math.round(it.get("carb").getAsDouble())).append(" g, béo ")
              .append(Math.round(it.get("fat").getAsDouble())).append(" g)\n");
            if (it.has("allergen")) {
                warn.append("- ⚠️ ").append(name).append(" có thể chứa ")
                    .append(it.get("allergen").getAsString()).append(" (bạn đã khai dị ứng)\n");
            }
        }
        sb.append("\nTổng ước tính: **").append(Math.round(total))
          .append(" kcal**. Đây là ước tính từ ảnh nên có thể lệch, bạn có thể chỉnh lại số liệu.");
        String notes = r.get("notes").getAsString();
        if (!notes.isEmpty()) sb.append("\n\nLưu ý: ").append(notes);
        if (warn.length() > 0) sb.append("\n\n").append(warn);
        return sb.toString();
    }

        private static boolean isB64(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=';
            if (!ok) return false;
        }
        return true;
    }

    // Ảnh thu nhỏ để lưu cùng lịch sử; không hợp lệ thì bỏ qua (không lưu ảnh)
    private static String cleanThumb(String t) {
        String prefix = "data:image/jpeg;base64,";
        if (t == null || !t.startsWith(prefix) || t.length() > 200_000) return "";
        return isB64(t.substring(prefix.length())) ? t : "";
    }

    private static String mealLabel(String m) {
        switch (m) {
            case "sang": return "bữa sáng";
            case "trua": return "bữa trưa";
            case "toi": return "bữa tối";
            default: return "ăn phụ";
        }
    }

    private static JsonObject errorJson(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", message);
        return o;
    }

    // Người dùng đã xác nhận/sửa món và ghi vào nhật ký: cập nhật lịch sử để bot nhớ đúng món
    private JsonObject handleSaved(User u, String cid, JsonObject in) throws IOException {
        String vid = str(in, "vid", 20);
        String meal = str(in, "meal", 10);
        if (!meal.equals("sang") && !meal.equals("trua") && !meal.equals("toi")) meal = "phu";

        JsonArray savedIn = in.has("items") && in.get("items").isJsonArray()
                ? in.getAsJsonArray("items") : new JsonArray();
        JsonArray saved = new JsonArray();
        StringBuilder sb = new StringBuilder("✓ Đã ghi vào nhật ký (" + mealLabel(meal) + "):\n");
        double total = 0;
        for (JsonElement el : savedIn) {
            if (!el.isJsonObject() || saved.size() >= 8) continue;
            JsonObject o = el.getAsJsonObject();
            String name = str(o, "name", 80);
            if (name.isEmpty()) continue;
            double kcal = round1(num(o, "kcal", 0, 5000));
            double protein = round1(num(o, "protein", 0, 1000));
            double carb = round1(num(o, "carb", 0, 1000));
            double fat = round1(num(o, "fat", 0, 1000));
            String portion = str(o, "portion", 40);

            JsonObject it = new JsonObject();
            it.addProperty("name", name);
            it.addProperty("portion", portion);
            it.addProperty("kcal", kcal);
            it.addProperty("protein", protein);
            it.addProperty("carb", carb);
            it.addProperty("fat", fat);
            saved.add(it);
            total += kcal;

            sb.append("- **").append(name).append("**");
            if (!portion.isEmpty()) sb.append(" (").append(portion).append(")");
            sb.append(": ").append(Math.round(kcal)).append(" kcal (đạm ").append(Math.round(protein))
              .append(" g, carb ").append(Math.round(carb)).append(" g, béo ").append(Math.round(fat)).append(" g)\n");
        }
        if (saved.size() == 0) return errorJson("Không có món hợp lệ để lưu.");
        sb.append("\nTổng: **").append(Math.round(total)).append(" kcal**.");
        String text = sb.toString();

        boolean found = false;
        synchronized ((u.id + "/" + cid).intern()) {
            List<String[]> history = store.load(u.id, cid);
            for (String[] t : history) {
                if (t.length > 3 && "model".equals(t[0]) && t[3] != null && t[3].startsWith("{")) {
                    try {
                        JsonObject ex = JsonParser.parseString(t[3]).getAsJsonObject();
                        if (!vid.isEmpty() && vid.equals(str(ex, "vid", 20))) {
                            ex.addProperty("saved", true);
                            ex.addProperty("meal", meal);
                            ex.add("savedItems", saved);
                            t[1] = text;   // bot nhớ danh sách món đã xác nhận
                            t[2] = text;   // và hiển thị lại đúng như vậy khi tải trang
                            t[3] = ex.toString();
                            found = true;
                            break;
                        }
                    } catch (Exception e) {
                        // bỏ qua mục không đọc được
                    }
                }
            }
            if (found) store.save(u.id, cid, history);
        }
        if (!found) return errorJson("Không tìm thấy kết quả ảnh này trong lịch sử.");
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("reply", text);
        return out;
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        String cid = HistoryStore.cleanId(in.has("cid") ? in.get("cid").getAsString() : null);
        if (cid == null) {
            resp.getWriter().write(errorJson("Thiếu mã cuộc trò chuyện, bạn tải lại trang (Ctrl + F5) nhé.").toString());
            return;
        }

        // Người dùng bấm "Ghi vào nhật ký"
        if ("saved".equals(str(in, "action", 20))) {
            resp.getWriter().write(handleSaved(u, cid, in).toString());
            return;
        }

        String image = in.has("image") ? in.get("image").getAsString() : "";
        String hint = in.has("hint") && !in.get("hint").isJsonNull() ? in.get("hint").getAsString() : "";
        hint = hint.replaceAll("\\s+", " ").trim();
        if (hint.length() > 80) hint = hint.substring(0, 80);
        String thumb = cleanThumb(in.has("thumb") && !in.get("thumb").isJsonNull() ? in.get("thumb").getAsString() : "");
        System.out.println("[vision] thumb dài " + thumb.length() + " ký tự, hint = \"" + hint + "\"");
        JsonObject out;

        try {
            int comma = image.indexOf(',');
            if (comma < 0 || image.length() > MAX_B64) {
                throw new IllegalArgumentException("Ảnh không hợp lệ hoặc quá lớn.");
            }
            String head = image.substring(0, comma);
            String b64 = image.substring(comma + 1);
            String mime;
            if (head.equals("data:image/jpeg;base64")) mime = "image/jpeg";
            else if (head.equals("data:image/png;base64")) mime = "image/png";
            else if (head.equals("data:image/webp;base64")) mime = "image/webp";
            else throw new IllegalArgumentException("Chỉ hỗ trợ ảnh JPG, PNG hoặc WebP.");

            String userText = "Hãy phân tích ảnh bữa ăn này.";
            if (!hint.isEmpty()) {
                userText += " Người dùng cho biết món trong ảnh là: \"" + hint + "\". "
                          + "Hãy dùng thông tin này để xác định món và ước lượng phần ăn.";
            }

            String raw = gemini.vision(systemPrompt(u), userText, mime, b64);
            JsonObject result = sanitize(parseJson(raw), u);
            String reply = buildReply(result);

            // Dữ liệu kèm theo để dựng lại bảng món khi tải lại trang
            String vid = UUID.randomUUID().toString().substring(0, 8);
            JsonObject extra = new JsonObject();
            extra.addProperty("vid", vid);
            extra.addProperty("saved", false);
            extra.add("result", result.deepCopy());

            String uid = u.id;
            synchronized ((uid + "/" + cid).intern()) {
                List<String[]> history = store.load(uid, cid);
                String userNote = hint.isEmpty() ? "[Người dùng gửi ảnh bữa ăn để nhận diện]"
                        : "[Người dùng gửi ảnh bữa ăn và cho biết là: " + hint + "]";
                history.add(new String[]{"user", userNote, hint.isEmpty() ? "📷 Ảnh món ăn" : "📷 " + hint, thumb});
                history.add(new String[]{"model", reply, reply, extra.toString()});
                while (history.size() > MAX_STORE) history.remove(0);
                store.save(uid, cid, history);
            }

            out = result;
            out.addProperty("ok", true);
            out.addProperty("reply", reply);
            out.addProperty("vid", vid);
        } catch (IllegalArgumentException e) {
            out = errorJson(e.getMessage());
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            out = errorJson("Không phân tích được ảnh: " + (m.length() > 300 ? m.substring(0, 300) : m));
        }
        resp.getWriter().write(out.toString());
    }
}