package nutrition;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class HistoryStore {
    // Lưu tại: C:\Users\<tên bạn>\nutrition_history\<mã người dùng>\<mã cuộc trò chuyện>.json
    private static final Path DIR = Paths.get(System.getProperty("user.home"), "nutrition_history");
    private static final Gson GSON = new Gson();
    private static final Type TYPE = new TypeToken<List<String[]>>() {}.getType();

    // Chỉ chấp nhận chữ, số, dấu gạch ngang (tránh bị lợi dụng tên file)
    public static String cleanId(String id) {
        if (id == null) return null;
        id = id.trim();
        return id.matches("[A-Za-z0-9\\-]{8,64}") ? id : null;
    }

    private Path file(String uid, String cid) {
        return DIR.resolve(uid).resolve(cid + ".json");
    }

    public synchronized List<String[]> load(String uid, String cid) {
        try {
            Path f = file(uid, cid);
            if (!Files.exists(f)) return new ArrayList<>();
            List<String[]> list = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), TYPE);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public synchronized void save(String uid, String cid, List<String[]> history) throws IOException {
        Files.createDirectories(DIR.resolve(uid));
        Files.writeString(file(uid, cid), GSON.toJson(history, TYPE), StandardCharsets.UTF_8);
    }

    public synchronized void delete(String uid, String cid) throws IOException {
        Files.deleteIfExists(file(uid, cid));
    }

    // Danh sách cuộc trò chuyện, mới nhất lên đầu. Mỗi phần tử: {mã, tiêu đề, thời gian sửa}
    public synchronized List<String[]> listMeta(String uid) {
        List<String[]> result = new ArrayList<>();
        Path dir = DIR.resolve(uid);
        if (!Files.isDirectory(dir)) return result;

        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String name = p.getFileName().toString();
                if (!name.endsWith(".json")) continue;
                String cid = name.substring(0, name.length() - 5);

                String title = "Cuộc trò chuyện";
                for (String[] t : load(uid, cid)) {
                    if (t[0].equals("user")) {
                        title = shorten(t.length > 2 ? t[2] : t[1]);
                        break;
                    }
                }
                long updated = Files.getLastModifiedTime(p).toMillis();
                result.add(new String[]{cid, title, String.valueOf(updated)});
            }
        } catch (IOException e) {
            // bỏ qua, trả về danh sách đã đọc được
        }
        result.sort((a, b) -> Long.compare(Long.parseLong(b[2]), Long.parseLong(a[2])));
        return result;
    }

    private static String shorten(String s) {
        s = s.replaceAll("\\s+", " ").trim();
        if (s.codePointCount(0, s.length()) > 40) {
            s = s.substring(0, s.offsetByCodePoints(0, 40)) + "…";
        }
        return s;
    }
}