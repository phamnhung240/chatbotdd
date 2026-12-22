package nutrition;

import com.google.gson.Gson;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.util.function.Consumer;

public class UserStore {
    // Lưu tại: C:\Users\<tên bạn>\nutrition_accounts\<tên đăng nhập>.json
    private static final Path DIR = Paths.get(System.getProperty("user.home"), "nutrition_accounts");
    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 120_000;

    public static boolean validUsername(String u) {
        return u != null && u.matches("[A-Za-z0-9_.]{3,30}");
    }

    private static Path file(String username) {
        return DIR.resolve(username.toLowerCase() + ".json");
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    public synchronized User register(String username, String password) throws Exception {
        if (!validUsername(username)) {
            throw new IllegalArgumentException("Tên đăng nhập gồm 3-30 ký tự: chữ không dấu, số, dấu _ hoặc dấu chấm.");
        }
        if (password == null || password.length() < 6) {
            throw new IllegalArgumentException("Mật khẩu cần ít nhất 6 ký tự.");
        }
        Files.createDirectories(DIR);

        User u = new User();
        u.id = UUID.randomUUID().toString();
        u.username = username;
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        u.salt = Base64.getEncoder().encodeToString(salt);
        u.iterations = ITERATIONS;
        u.hash = Base64.getEncoder().encodeToString(pbkdf2(password, salt, ITERATIONS));
        u.created = System.currentTimeMillis();

        try (Writer w = Files.newBufferedWriter(file(username), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
            GSON.toJson(u, w);
        } catch (FileAlreadyExistsException e) {
            throw new IllegalArgumentException("Tên đăng nhập đã tồn tại, bạn chọn tên khác nhé.");
        }
        return u;
    }

    public synchronized User find(String username) {
        try {
            if (!validUsername(username)) return null;
            Path f = file(username);
            if (!Files.exists(f)) return null;
            return GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), User.class);
        } catch (Exception e) {
            return null;
        }
    }

    public User login(String username, String password) {
        User u = find(username);
        if (u == null || password == null) return null;
        try {
            byte[] expected = Base64.getDecoder().decode(u.hash);
            byte[] actual = pbkdf2(password, Base64.getDecoder().decode(u.salt), u.iterations);
            return MessageDigest.isEqual(expected, actual) ? u : null;
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized void saveProfile(String username, Profile p) throws IOException {
        User u = find(username);
        if (u == null) throw new IOException("Không tìm thấy tài khoản.");
        u.profile = p;
        Files.writeString(file(username), GSON.toJson(u), StandardCharsets.UTF_8);
    }
        // Đọc tài khoản, chỉnh sửa rồi ghi lại (dùng cho mục tiêu và cập nhật cân nặng)
    public synchronized void update(String username, Consumer<User> change) throws IOException {
        User u = find(username);
        if (u == null) throw new IOException("Không tìm thấy tài khoản.");
        change.accept(u);
        Files.writeString(file(username), GSON.toJson(u), StandardCharsets.UTF_8);
    }

    // Người đang đăng nhập trong phiên hiện tại (null nếu chưa đăng nhập)
    public User currentUser(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        if (s == null) return null;
        return find((String) s.getAttribute("username"));
    }
}