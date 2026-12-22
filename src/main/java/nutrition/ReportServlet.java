package nutrition;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@WebServlet(name = "ReportServlet", urlPatterns = {"/report"})
public class ReportServlet extends HttpServlet {

    public static class Row {
        public String date;
        public double kcal, protein, carb, fat, weightKg;
        public int waterMl;
        public boolean logged;
    }

    public static class Summary {
        public int daysLogged, daysOnTarget, waterDays;
        public double avgKcal, avgProtein, avgCarb, avgFat, avgWater, weightFirst, weightLast;
    }

    public static class Report {
        public List<Row> series = new ArrayList<>();
        public Summary summary = new Summary();
        public LogStore.Targets targets;
    }

    private static final Gson GSON = new Gson();

    private static final String AI_SYSTEM =
            "Bạn là chuyên gia dinh dưỡng thân thiện, viết tiếng Việt. "
            + "Hãy nhận xét thói quen ăn uống của người dùng CHỈ dựa trên số liệu được cung cấp, không bịa số liệu. "
            + "Trình bày đúng 3 phần, mỗi phần có tiêu đề in đậm bằng ** và 2-3 gạch đầu dòng ngắn: "
            + "**Thói quen tốt**, **Điểm cần cải thiện**, **Gợi ý cho giai đoạn tới**. "
            + "Tổng cộng không quá 14 dòng, không dùng bảng, không dùng tiêu đề #. "
            + "Nêu số liệu cụ thể (calo trung bình, đạm, nước, số ngày đạt mục tiêu). "
            + "Nếu số ngày có ghi nhận ít hơn 3, hãy nói rõ dữ liệu còn ít nên nhận xét chỉ mang tính tham khảo. "
            + "Tôn trọng hồ sơ: không gợi ý thực phẩm dị ứng, lưu ý bệnh nền và chế độ ăn đặc biệt. Bạn không thay thế bác sĩ. "
            + "Nếu thấy dấu hiệu ăn quá ít (dưới 1200 kcal/ngày trong nhiều ngày) hoặc ăn kiêng quá mức, "
            + "hãy nhẹ nhàng khuyên ăn đủ và tham khảo chuyên gia, tuyệt đối không khen việc ăn ít.";

    private final UserStore users = new UserStore();
    private final LogStore logs = new LogStore();
    private final GeminiClient gemini = new GeminiClient();

    private static void notLoggedIn(HttpServletResponse resp) throws IOException {
        resp.setStatus(401);
        JsonObject o = new JsonObject();
        o.addProperty("error", "login");
        resp.getWriter().write(o.toString());
    }

    // Gom số liệu 7 ngày (tuần) hoặc 30 ngày (tháng) kết thúc ở endDate
    private Report build(User u, String range, String endDate) {
        int n = range.equals("month") ? 30 : 7;
        LocalDate end = LocalDate.parse(endDate);
        LogStore.Data data = logs.load(u.id);
        LogStore.Targets tg = LogStore.targetsFor(u);

        Report r = new Report();
        r.targets = tg;
        Summary s = r.summary;
        double sk = 0, sp = 0, sc = 0, sf = 0, sw = 0;

        for (int i = n - 1; i >= 0; i--) {
            String key = end.minusDays(i).toString();
            LogStore.DayLog dl = data.days.get(key);
            Row row = new Row();
            row.date = key;
            if (dl != null) {
                LogStore.Totals t = LogStore.totals(dl);
                row.kcal = t.kcal;
                row.protein = t.protein;
                row.carb = t.carb;
                row.fat = t.fat;
                row.waterMl = dl.waterMl;
                row.weightKg = dl.weightKg;
                row.logged = !dl.entries.isEmpty();
            }
            r.series.add(row);

            if (row.logged) {
                s.daysLogged++;
                sk += row.kcal;
                sp += row.protein;
                sc += row.carb;
                sf += row.fat;
                if (tg.kcal > 0 && Math.abs(row.kcal - tg.kcal) <= 0.1 * tg.kcal) s.daysOnTarget++;
            }
            if (row.waterMl > 0) {
                s.waterDays++;
                sw += row.waterMl;
            }
            if (row.weightKg > 0) {
                if (s.weightFirst == 0) s.weightFirst = row.weightKg;
                s.weightLast = row.weightKg;
            }
        }
        if (s.daysLogged > 0) {
            s.avgKcal = Math.round(sk / s.daysLogged);
            s.avgProtein = Math.round(sp / s.daysLogged);
            s.avgCarb = Math.round(sc / s.daysLogged);
            s.avgFat = Math.round(sf / s.daysLogged);
        }
        if (s.waterDays > 0) s.avgWater = Math.round(sw / s.waterDays);
        return r;
    }

    private String aiPrompt(User u, Report r, String range) {
        Summary s = r.summary;
        LogStore.Targets tg = r.targets;
        StringBuilder sb = new StringBuilder();
        sb.append("Hãy nhận xét ").append(r.series.size()).append(" ngày gần nhất (từ ")
          .append(r.series.get(0).date).append(" đến ").append(r.series.get(r.series.size() - 1).date).append(").\n");
        sb.append(u.profile.toPrompt());
        sb.append(GoalPlanner.promptFor(u.profile, u.goal)).append("\n");
        if (tg.kcal > 0) {
            sb.append("Mục tiêu mỗi ngày: ").append((long) tg.kcal).append(" kcal, đạm ").append((long) tg.proteinG)
              .append(" g, carb ").append((long) tg.carbG).append(" g, chất béo ").append((long) tg.fatG)
              .append(" g, nước ").append(tg.waterMl).append(" ml.\n");
        } else {
            sb.append("Người dùng chưa có mục tiêu calo (hồ sơ chưa đủ).\n");
        }
        sb.append("Số ngày có ghi bữa ăn: ").append(s.daysLogged).append("/").append(r.series.size())
          .append("; số ngày calo trong khoảng ±10% mục tiêu: ").append(s.daysOnTarget).append(".\n");
        sb.append("Trung bình các ngày có ghi: ").append((long) s.avgKcal).append(" kcal, đạm ").append((long) s.avgProtein)
          .append(" g, carb ").append((long) s.avgCarb).append(" g, chất béo ").append((long) s.avgFat).append(" g");
        if (s.waterDays > 0) sb.append(", nước ").append((long) s.avgWater).append(" ml");
        sb.append(".\n");
        if (s.weightFirst > 0) {
            sb.append("Cân nặng: từ ").append(s.weightFirst).append(" kg đến ").append(s.weightLast).append(" kg.\n");
        }
        sb.append("Số liệu từng ngày có ghi:\n");
        for (Row row : r.series) {
            if (!row.logged) continue;
            sb.append("- ").append(row.date).append(": ").append((long) row.kcal).append(" kcal, đạm ")
              .append((long) row.protein).append(" g, carb ").append((long) row.carb).append(" g, béo ")
              .append((long) row.fat).append(" g, nước ").append(row.waterMl).append(" ml");
            if (row.weightKg > 0) sb.append(", cân ").append(row.weightKg).append(" kg");
            sb.append("\n");
        }
        return sb.toString();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        String range = "month".equals(req.getParameter("range")) ? "month" : "week";
        String date = LogStore.cleanDate(req.getParameter("date"));
        if (date == null) date = LocalDate.now().toString();

        JsonObject out = GSON.toJsonTree(build(u, range, date)).getAsJsonObject();
        out.addProperty("ok", true);
        resp.getWriter().write(out.toString());
    }

    // action = ai
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        User u = users.currentUser(req);
        if (u == null) { notLoggedIn(resp); return; }

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        String range = in.has("range") && "month".equals(in.get("range").getAsString()) ? "month" : "week";
        String date = LogStore.cleanDate(in.has("date") ? in.get("date").getAsString() : null);
        if (date == null) date = LocalDate.now().toString();

        JsonObject out = new JsonObject();
        Report r = build(u, range, date);
        if (r.summary.daysLogged == 0) {
            out.addProperty("ok", false);
            out.addProperty("error", "Chưa có bữa ăn nào được ghi trong khoảng thời gian này. Hãy ghi vài bữa ở phần Tổng kết ngày trước.");
        } else {
            try {
                List<String[]> msgs = new ArrayList<>();
                msgs.add(new String[]{"user", aiPrompt(u, r, range)});
                out.addProperty("reply", gemini.chat(msgs, AI_SYSTEM));
                out.addProperty("ok", true);
            } catch (Exception e) {
                out.addProperty("ok", false);
                out.addProperty("error", "Bot đang gặp lỗi: " + e.getMessage());
            }
        }
        resp.getWriter().write(out.toString());
    }
}