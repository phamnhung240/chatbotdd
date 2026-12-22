package nutrition;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

public class GeminiClient {
    private static final String MODEL = "gemini-3.5-flash-lite";        // model cho chat (giữ tên bạn đang dùng)
    private static final String VISION_MODEL = "gemini-3.5-flash";      // model cho nhận diện ảnh (mạnh hơn)
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static String apiKey() {
        String k = System.getenv("GEMINI_API_KEY");
        if (k == null || k.isBlank()) {
            throw new IllegalStateException("Chưa đặt biến môi trường GEMINI_API_KEY");
        }
        return k;
    }

    private static JsonObject systemInstruction(String text) {
        JsonObject part = new JsonObject();
        part.addProperty("text", text);
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject si = new JsonObject();
        si.add("parts", parts);
        return si;
    }

    private static String send(String model, JsonObject body) throws Exception {
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            throw new RuntimeException("Gemini trả lỗi " + res.statusCode() + ": " + res.body());
        }
        return extractText(res.body());
    }

    // Ghép các đoạn văn bản trong câu trả lời (bỏ qua phần "suy nghĩ" nếu có)
    private static String extractText(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("candidates") || root.getAsJsonArray("candidates").size() == 0) {
            throw new RuntimeException("Gemini không trả về nội dung (có thể yêu cầu bị chặn).");
        }
        JsonObject cand = root.getAsJsonArray("candidates").get(0).getAsJsonObject();
        if (!cand.has("content") || !cand.getAsJsonObject("content").has("parts")) {
            throw new RuntimeException("Gemini không trả về nội dung (có thể yêu cầu bị chặn).");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement el : cand.getAsJsonObject("content").getAsJsonArray("parts")) {
            JsonObject p = el.getAsJsonObject();
            if (p.has("thought") && p.get("thought").getAsBoolean()) continue;
            if (p.has("text")) sb.append(p.get("text").getAsString());
        }
        return sb.toString();
    }

    // history: mỗi phần tử là {vai trò, nội dung}; vai trò là "user" hoặc "model"
    public String chat(List<String[]> history, String systemPrompt) throws Exception {
        JsonArray contents = new JsonArray();
        for (String[] turn : history) {
            JsonObject part = new JsonObject();
            part.addProperty("text", turn[1]);
            JsonArray parts = new JsonArray();
            parts.add(part);
            JsonObject content = new JsonObject();
            content.addProperty("role", turn[0]);
            content.add("parts", parts);
            contents.add(content);
        }
        JsonObject body = new JsonObject();
        body.add("systemInstruction", systemInstruction(systemPrompt));
        body.add("contents", contents);
        return send(MODEL, body);
    }

    // Gửi 1 ảnh (base64) kèm câu hỏi, yêu cầu trả về JSON
    public String vision(String systemPrompt, String userText, String mimeType, String base64) throws Exception {
        JsonObject inline = new JsonObject();
        inline.addProperty("mimeType", mimeType);
        inline.addProperty("data", base64);
        JsonObject imagePart = new JsonObject();
        imagePart.add("inlineData", inline);
        JsonObject textPart = new JsonObject();
        textPart.addProperty("text", userText);

        JsonArray parts = new JsonArray();
        parts.add(imagePart);
        parts.add(textPart);
        JsonObject content = new JsonObject();
        content.addProperty("role", "user");
        content.add("parts", parts);
        JsonArray contents = new JsonArray();
        contents.add(content);

        JsonObject gen = new JsonObject();
        gen.addProperty("responseMimeType", "application/json");
        gen.addProperty("temperature", 0.2);

        JsonObject body = new JsonObject();
        body.add("systemInstruction", systemInstruction(systemPrompt));
        body.add("contents", contents);
        body.add("generationConfig", gen);
        return send(VISION_MODEL, body);
    }
}