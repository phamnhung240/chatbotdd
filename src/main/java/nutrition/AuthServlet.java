package nutrition;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;

@WebServlet(name = "AuthServlet", urlPatterns = {"/auth"})
public class AuthServlet extends HttpServlet {

    private final UserStore users = new UserStore();

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static void startSession(HttpServletRequest req, User u) {
        HttpSession old = req.getSession(false);
        if (old != null) old.invalidate();          // tạo phiên mới để an toàn hơn
        HttpSession s = req.getSession(true);
        s.setAttribute("username", u.username);
        s.setMaxInactiveInterval(8 * 60 * 60);      // 8 giờ không hoạt động thì đăng xuất
    }

    // Hỏi xem đã đăng nhập chưa
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        User u = users.currentUser(req);
        JsonObject out = new JsonObject();
        out.addProperty("loggedIn", u != null);
        if (u != null) out.addProperty("username", u.username);
        resp.getWriter().write(out.toString());
    }

    // action = register | login | logout
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");

        JsonObject in = JsonParser.parseReader(req.getReader()).getAsJsonObject();
        String action = str(in, "action");
        String username = str(in, "username").trim();
        String password = str(in, "password");
        JsonObject out = new JsonObject();

        try {
            if (action.equals("register")) {
                User u = users.register(username, password);
                startSession(req, u);
                out.addProperty("ok", true);
                out.addProperty("username", u.username);
            } else if (action.equals("login")) {
                User u = users.login(username, password);
                if (u == null) {
                    Thread.sleep(500); // làm chậm việc dò mật khẩu
                    out.addProperty("ok", false);
                    out.addProperty("error", "Sai tên đăng nhập hoặc mật khẩu.");
                } else {
                    startSession(req, u);
                    out.addProperty("ok", true);
                    out.addProperty("username", u.username);
                }
            } else if (action.equals("logout")) {
                HttpSession s = req.getSession(false);
                if (s != null) s.invalidate();
                out.addProperty("ok", true);
            } else {
                out.addProperty("ok", false);
                out.addProperty("error", "Yêu cầu không hợp lệ.");
            }
        } catch (IllegalArgumentException e) {
            out.addProperty("ok", false);
            out.addProperty("error", e.getMessage());
        } catch (Exception e) {
            out.addProperty("ok", false);
            out.addProperty("error", "Lỗi máy chủ: " + e.getMessage());
        }
        resp.getWriter().write(out.toString());
    }
}