package nutrition;

public class User {
    public String id;
    public String username;
    public String salt;     // Base64
    public String hash;     // Base64 (mật khẩu đã băm, không lưu mật khẩu gốc)
    public int iterations;
    public long created;
    public Profile profile = new Profile();
    public Goal goal = new Goal();
}