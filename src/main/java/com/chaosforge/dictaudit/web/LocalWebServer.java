package com.chaosforge.dictaudit.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 本地工作台 HTTP 服务：仅监听 127.0.0.1，作为桌面窗口的渲染载体（不是入站集成面）。
 *
 * <p>静态资源来自 jar 内的 web/ 目录；{@code /api/findings.json} 从 out/audit.csv 读当前批次结论，
 * 供工作台候选表注入真实数据。所有响应无缓存，便于改版即时刷新。
 */
public final class LocalWebServer {

  private final int port;
  private final Path workDir;
  private HttpServer server;

  public LocalWebServer(int port, Path workDir) {
    this.port = port;
    this.workDir = workDir;
  }

  public int port() {
    return server == null ? port : server.getAddress().getPort();
  }

  public String baseUrl() {
    return "http://127.0.0.1:" + port() + "/";
  }

  /** 启动服务（非阻塞）。 */
  public void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
    server.createContext("/", new StaticHandler());
    server.createContext("/api/findings.json", new FindingsHandler());
    server.createContext("/api/metrics.json", new MetricsHandler());
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
  }

  public void stop() {
    if (server != null) {
      server.stop(0);
      server = null;
    }
  }

  private static void send(HttpExchange exchange, int status, String body, String contentType)
      throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
    exchange.getResponseHeaders().set("Cache-Control", "no-store");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream os = exchange.getResponseBody()) {
      os.write(bytes);
    }
  }

  private static final Map<String, String> MIME = new java.util.HashMap<>();

  static {
    MIME.put(".html", "text/html");
    MIME.put(".css", "text/css");
    MIME.put(".js", "application/javascript");
    MIME.put(".svg", "image/svg+xml");
    MIME.put(".json", "application/json");
    MIME.put(".png", "image/png");
    MIME.put(".jpg", "image/jpeg");
  }

  private final class StaticHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
      String path = exchange.getRequestURI().getPath();
      if (path.equals("/") || path.isEmpty()) {
        path = "/index.html";
      }
      // 安全：拒绝路径穿越
      if (path.contains("..")) {
        send(exchange, 403, "禁止访问", "text/plain");
        return;
      }
      String resource = "web" + path;
      var stream = LocalWebServer.class.getClassLoader().getResourceAsStream(resource);
      if (stream == null) {
        // 兜底：工作目录下的文件（便于改版即时刷新，不走打包）
        Path disk = workDir.resolve("src/main/resources" + resource);
        if (Files.exists(disk) && Files.isRegularFile(disk)) {
          String ext = extOf(path);
          send(exchange, 200, new String(Files.readAllBytes(disk), StandardCharsets.UTF_8),
              MIME.getOrDefault(ext, "application/octet-stream"));
          return;
        }
        send(exchange, 404, "未找到：" + path, "text/plain");
        return;
      }
      String ext = extOf(path);
      send(exchange, 200, new String(stream.readAllBytes(), StandardCharsets.UTF_8),
          MIME.getOrDefault(ext, "application/octet-stream"));
    }
  }

  private static String extOf(String path) {
    int dot = path.lastIndexOf('.');
    return dot < 0 ? "" : path.substring(dot);
  }

  private final class FindingsHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
      Path csv = workDir.resolve("out/audit.csv");
      StringBuilder json = new StringBuilder("{\"findings\":[");
      if (Files.exists(csv)) {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        boolean first = true;
        for (int i = 1; i < lines.size(); i++) {
          String line = lines.get(i).trim();
          if (line.isEmpty()) {
            continue;
          }
          String[] cells = parseCsv(line);
          if (cells.length < 7) {
            continue;
          }
          if (!first) {
            json.append(",");
          }
          first = false;
          json.append("{\"code\":").append(quote(cells[0]))
              .append(",\"name\":").append(quote(cells[1]))
              .append(",\"verdict\":").append(quote(cells[2]))
              .append(",\"basisRule\":").append(quote(cells[3]))
              .append(",\"basisSource\":").append(quote(cells[4]))
              .append(",\"sourceFile\":").append(quote(cells[5]))
              .append(",\"sourceRow\":").append(cells[6])
              .append(",\"checked\":false}");
        }
      }
      json.append("],\"batch\":\"当前批次\"}");
      send(exchange, 200, json.toString(), "application/json");
    }
  }

  private final class MetricsHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
      Path csv = workDir.resolve("out/metrics.csv");
      StringBuilder json = new StringBuilder("{\"metrics\":[");
      if (Files.exists(csv)) {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        boolean first = true;
        for (int i = 1; i < lines.size(); i++) {
          String line = lines.get(i).trim();
          if (line.isEmpty()) {
            continue;
          }
          String[] cells = parseCsv(line);
          if (cells.length < 3) {
            continue;
          }
          if (!first) {
            json.append(",");
          }
          first = false;
          json.append("{\"metric\":").append(quote(cells[0]))
              .append(",\"value\":").append(quote(cells[1]))
              .append(",\"type\":").append(quote(cells[2])).append("}");
        }
      }
      json.append("]}");
      send(exchange, 200, json.toString(), "application/json");
    }
  }

  private static String[] parseCsv(String line) {
    // CSV 引号转义解析（含逗号/引号/换行的单元格）
    List<String> cells = new java.util.ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean inQuotes = false;
    for (int i = 0; i < line.length(); i++) {
      char ch = line.charAt(i);
      if (ch == '"') {
        if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
          current.append('"');
          i++;
        } else {
          inQuotes = !inQuotes;
        }
      } else if (ch == ',' && !inQuotes) {
        cells.add(current.toString());
        current.setLength(0);
      } else {
        current.append(ch);
      }
    }
    cells.add(current.toString());
    return cells.toArray(new String[0]);
  }

  private static String quote(String value) {
    if (value == null) {
      return "null";
    }
    StringBuilder sb = new StringBuilder("\"");
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      switch (ch) {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        default: sb.append(ch);
      }
    }
    return sb.append('"').toString();
  }
}
