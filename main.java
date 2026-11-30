import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
class Event {
    int id;
    String name, date, venue;
    int maxSeats = -1;
    int registered = 0;

    Event(int id, String name, String date, String venue, int maxSeats, int registered) {
        this.id = id; this.name = name; this.date = date;
        this.venue = venue; this.maxSeats = maxSeats; this.registered = registered;
    }

    String toJson() {
        return "{\"id\":" + id + ",\"name\":\"" + esc(name) + "\",\"date\":\"" + esc(date)
             + "\",\"venue\":\"" + esc(venue) + "\",\"maxSeats\":" + maxSeats
             + ",\"registered\":" + registered + "}";
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}

public class Main {
    // ----- MySQL settings: maathunga -----
    static final String DB_URL  = "jdbc:mysql://localhost:3306/cms_db";
    static final String DB_USER = "root";
    static final String DB_PASS = "m1@a2$d3*a4+n=me";

    static Connection getConn() throws SQLException {
        return DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
    }

    public static void main(String[] args) throws IOException {
        try (Connection c = getConn()) {
            System.out.println("MySQL connected!");
        } catch (SQLException e) {
            System.out.println("MySQL connection FAILED: " + e.getMessage());
            return;
        }

       int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));

HttpServer server = HttpServer.create(
    new InetSocketAddress("0.0.0.0", port), 0
);
        server.createContext("/api/events", Main::handleEvents);
        server.createContext("/api/register", Main::handleRegister);
        server.createContext("/api/students", Main::handleStudents);
        server.createContext("/api/export", Main::handleExport);
        server.createContext("/", Main::handlePage);
        server.start();
        System.out.println("Server running. Open http://localhost:8080");
    }

    static void handlePage(HttpExchange ex) throws IOException {
        if (!ex.getRequestURI().getPath().equals("/")) {
            send(ex, 404, "text/plain", "Not found");
            return;
        }
        String html = Files.readString(Path.of("index.html"));
        send(ex, 200, "text/html", html);
    }

    // GET = events list, POST = puthu event add
    static void handleEvents(HttpExchange ex) throws IOException {
        System.out.println("[REQUEST] " + ex.getRequestMethod() + " /api/events");
        try (Connection c = getConn()) {

            if (ex.getRequestMethod().equals("GET")) {
                StringBuilder sb = new StringBuilder("[");
                String sql = "SELECT id, name, event_date, venue, max_seats, registered FROM events ORDER BY id";
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                    boolean first = true;
                    while (rs.next()) {
                        if (!first) sb.append(",");
                        first = false;
                        Event e = new Event(rs.getInt("id"), rs.getString("name"),
                                rs.getString("event_date"), rs.getString("venue"),
                                rs.getInt("max_seats"), rs.getInt("registered"));
                        sb.append(e.toJson());
                    }
                }
                send(ex, 200, "application/json", sb.append("]").toString());
                return;
            }

            Map<String, String> f = parseForm(readBody(ex));
            int id = Integer.parseInt(f.getOrDefault("id", "").trim());
            String name = f.getOrDefault("name", "").trim();
            String date = f.getOrDefault("date", "").trim();
            String venue = f.getOrDefault("venue", "").trim();

            if (name.isEmpty() || date.isEmpty() || venue.isEmpty()) {
                error(ex, "Please fill in all fields."); return;
            }
            if (name.length() > 100 || venue.length() > 100) {
                error(ex, "Name and venue must be under 100 characters."); return;
            }

            int seats = -1;
            if (!isOutdoor(venue)) {
                seats = Integer.parseInt(f.getOrDefault("seats", "").trim());
                if (seats < 1) { error(ex, "Max seats must be at least 1."); return; }
            }

            String sql = "INSERT INTO events (id, name, event_date, venue, max_seats, registered) VALUES (?, ?, ?, ?, ?, 0)";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setInt(1, id);
                ps.setString(2, name);
                ps.setDate(3, java.sql.Date.valueOf(date));
                ps.setString(4, venue);
                ps.setInt(5, seats);
                ps.executeUpdate();
            } catch (SQLIntegrityConstraintViolationException dup) {
                error(ex, "Event ID " + id + " already exists."); return;
            }

            System.out.println("[ADD] " + id + " | " + name + " | " + venue);
            send(ex, 200, "application/json", "{\"ok\":true}");

        } catch (IllegalArgumentException e) {
            error(ex, "Please enter valid numbers and date.");
        } catch (SQLException e) {
            dbError(ex, e);
        }
    }

    // POST = student details-oda event-ku register
    static void handleRegister(HttpExchange ex) throws IOException {
        try (Connection c = getConn()) {
            Map<String, String> f = parseForm(readBody(ex));
            int id = Integer.parseInt(f.getOrDefault("id", "").trim());
            String name  = f.getOrDefault("studentName", "").trim();
            String email = f.getOrDefault("email", "").trim();
            String phone = f.getOrDefault("phone", "").trim();
            String dept  = f.getOrDefault("department", "").trim();

            if (name.isEmpty() || email.isEmpty() || phone.isEmpty()) {
                error(ex, "Please fill name, email and phone."); return;
            }
            if (name.length() > 100 || email.length() > 100 || dept.length() > 100) {
                error(ex, "Each field must be under 100 characters."); return;
            }
            if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                error(ex, "Please enter a valid email."); return;
            }
            if (!phone.matches("[0-9+ ()-]{7,15}")) {
                error(ex, "Please enter a valid phone number."); return;
            }

            c.setAutoCommit(false);

            // 1. Seat irundha count +1
            String up = "UPDATE events SET registered = registered + 1 "
                      + "WHERE id = ? AND (max_seats = -1 OR registered < max_seats)";
            try (PreparedStatement ps = c.prepareStatement(up)) {
                ps.setInt(1, id);
                if (ps.executeUpdate() != 1) {
                    c.rollback();
                    try (PreparedStatement p2 = c.prepareStatement("SELECT 1 FROM events WHERE id = ?")) {
                        p2.setInt(1, id);
                        try (ResultSet rs = p2.executeQuery()) {
                            error(ex, rs.next() ? "Event is full." : "Event not found.");
                        }
                    }
                    return;
                }
            }

            // 2. Student details save
            String ins = "INSERT INTO registrations (event_id, student_name, email, phone, department) VALUES (?, ?, ?, ?, ?)";
            try (PreparedStatement ps = c.prepareStatement(ins)) {
                ps.setInt(1, id);
                ps.setString(2, name);
                ps.setString(3, email);
                ps.setString(4, phone);
                ps.setString(5, dept);
                ps.executeUpdate();
            } catch (SQLIntegrityConstraintViolationException dup) {
                c.rollback();
                error(ex, "This email is already registered for this event.");
                return;
            }

            c.commit();
            System.out.println("[REGISTER] event " + id + " <- " + name + " (" + email + ")");
            send(ex, 200, "application/json", "{\"ok\":true}");

        } catch (NumberFormatException e) {
            error(ex, "Invalid event ID.");
        } catch (SQLException e) {
            dbError(ex, e);
        }
    }

    // GET = ellaa registrations JSON (web page table-kku)
    static void handleStudents(HttpExchange ex) throws IOException {
        try (Connection c = getConn()) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (String[] r : fetchRegistrations(c)) {
                if (!first) sb.append(",");
                first = false;
                sb.append("[");
                for (int i = 0; i < r.length; i++) {
                    if (i > 0) sb.append(",");
                    sb.append("\"").append(Event.esc(r[i])).append("\"");
                }
                sb.append("]");
            }
            send(ex, 200, "application/json", sb.append("]").toString());
        } catch (SQLException e) {
            dbError(ex, e);
        }
    }

    // GET = Excel (CSV) download
    static void handleExport(HttpExchange ex) throws IOException {
        try (Connection c = getConn()) {
            StringBuilder sb = new StringBuilder("\uFEFF"); // BOM: Excel-la Tamil/Unicode sariyaa theriya
            sb.append("Reg ID,Student Name,Email,Phone,Department,Event ID,Event Name,Event Date,Venue,Registered At\r\n");
            for (String[] r : fetchRegistrations(c)) {
                for (int i = 0; i < r.length; i++) {
                    if (i > 0) sb.append(",");
                    sb.append(csv(r[i], i != 3)); // 3 = phone
                }
                sb.append("\r\n");
            }
            ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"cms_registrations.csv\"");
            send(ex, 200, "text/csv", sb.toString());
            System.out.println("[EXPORT] Excel file downloaded");
        } catch (SQLException e) {
            dbError(ex, e);
        }
    }

    static List<String[]> fetchRegistrations(Connection c) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        String sql = "SELECT r.reg_id, r.student_name, r.email, r.phone, r.department, "
                   + "e.id, e.name, e.event_date, e.venue, r.reg_time "
                   + "FROM registrations r JOIN events e ON e.id = r.event_id ORDER BY r.reg_id";
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String dept = rs.getString(5);
                String t = rs.getString(10);
                if (t != null && t.length() > 19) t = t.substring(0, 19);
                rows.add(new String[] {
                    rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    dept == null ? "" : dept,
                    rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), t
                });
            }
        }
        return rows;
    }

    static boolean isOutdoor(String venue) {
        String v = venue.toLowerCase();
        return v.contains("ground") || v.contains("outside")
            || v.contains("outdoor") || v.contains("field")
            || v.contains("stadium") || v.contains("court");
    }

    // ---------- helpers ----------
    static String csv(String s, boolean guard) {
        if (s == null) s = "";
        // Excel formula injection thadukka: = + - @ la start aana ' serkkum
        if (guard && !s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    static String readBody(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    static Map<String, String> parseForm(String body) throws UnsupportedEncodingException {
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                map.put(URLDecoder.decode(kv[0], "UTF-8"), URLDecoder.decode(kv[1], "UTF-8"));
            }
        }
        return map;
    }

    static void error(HttpExchange ex, String msg) throws IOException {
        send(ex, 400, "application/json", "{\"error\":\"" + Event.esc(msg) + "\"}");
    }

    static void dbError(HttpExchange ex, SQLException e) throws IOException {
        e.printStackTrace();
        send(ex, 500, "application/json", "{\"error\":\"Database error. Check the Java terminal.\"}");
    }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}