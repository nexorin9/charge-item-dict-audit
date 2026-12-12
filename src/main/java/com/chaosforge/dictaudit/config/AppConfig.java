package com.chaosforge.dictaudit.config;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 配置面：端点、路径、超时、分页全部环境变量可覆盖（config.properties.example / .env.example）。
 *
 * <p>凭据一律从环境变量读，代码内无硬编码。缺 base_url / model 时启动即报中文错误并点名变量，
 * 不带着半成品配置往下跑。
 */
public final class AppConfig {

  private static final AppConfig INSTANCE = new AppConfig();

  private AppConfig() {}

  public static AppConfig get() {
    return INSTANCE;
  }

  private static String env(String name) {
    String value = System.getenv(name);
    return value == null || value.trim().isEmpty() ? null : value.trim();
  }

  private static String envOr(String name, String fallback) {
    String value = env(name);
    return value == null ? fallback : value;
  }

  private static int envInt(String name, int fallback) {
    String value = env(name);
    if (value == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  // ---- 出站 HIS 字典维护接口 ----
  public String hisDictBaseUrl() {
    return env("HIS_DICT_BASE_URL");
  }

  public String hisDictToken() {
    return env("HIS_DICT_TOKEN");
  }

  /** 出站调整单路径（真实协议形状）。 */
  public String hisChangePath() {
    return envOr("HIS_CHANGE_PATH", "/api/v1/charge-item-dict/changes");
  }

  /** 入站 HIS 字典接口路径。 */
  public String hisItemsPath() {
    return envOr("HIS_ITEMS_PATH", "/api/v1/charge-items");
  }

  // ---- 只读数据库视图 ----
  public String dbUrl() {
    return env("HIS_DICT_DB_URL");
  }

  public String dbUser() {
    return env("HIS_DICT_DB_USER");
  }

  public String dbPassword() {
    return env("HIS_DICT_DB_PASSWORD");
  }

  public String dbView() {
    return envOr("HIS_DICT_DB_VIEW", "v_his_charge_item_dict");
  }

  // ---- 模型网关 ----
  public String modelBaseUrl() {
    return env("MODEL_BASE_URL");
  }

  public String modelApiKey() {
    return env("MODEL_API_KEY");
  }

  public String modelName() {
    return env("MODEL_NAME");
  }

  public int modelTimeoutSeconds() {
    return envInt("MODEL_TIMEOUT_SECONDS", 30);
  }

  public int modelMaxRetries() {
    return Math.min(2, Math.max(0, envInt("MODEL_MAX_RETRIES", 1)));
  }

  public double modelTemperature() {
    String value = env("MODEL_TEMPERATURE");
    if (value == null) {
      return 0.0;
    }
    try {
      return Double.parseDouble(value);
    } catch (NumberFormatException e) {
      return 0.0;
    }
  }

  public int modelMaxTokens() {
    return envInt("MODEL_MAX_TOKENS", 512);
  }

  /** 并发判定上限，默认 4，超出的排队。 */
  public int modelConcurrency() {
    return Math.max(1, envInt("MODEL_CONCURRENCY", 4));
  }

  /** 连续失败熔断阈值，默认 20。 */
  public int modelCircuitThreshold() {
    return Math.max(1, envInt("MODEL_CIRCUIT_THRESHOLD", 20));
  }

  /** 校验模型配置是否齐备，缺项时抛中文错误并点名变量。 */
  public void requireModelConfig() {
    StringBuilder missing = new StringBuilder();
    if (modelBaseUrl() == null) {
      missing.append("MODEL_BASE_URL ");
    }
    if (modelName() == null) {
      missing.append("MODEL_NAME");
    }
    if (missing.length() > 0) {
      throw new IllegalStateException(
          "模型配置缺失：" + missing.toString().trim() + "，请设置对应环境变量（E-MODEL-CONFIG）");
    }
  }

  // ---- 路径与分页 ----
  public Path dictInbox() {
    return Paths.get(envOr("DICT_INBOX", "dict-inbox"));
  }

  public Path stateDb() {
    return Paths.get(envOr("STATE_DB", "data/state.db"));
  }

  public Path inboxLogs() {
    return Paths.get(envOr("LOG_DIR", "logs"));
  }

  public int pageSize() {
    return Math.max(1, envInt("HIS_PAGE_SIZE", 500));
  }

  public int connectTimeoutMs() {
    return Math.max(100, envInt("HTTP_CONNECT_TIMEOUT_MS", 5000));
  }

  public int candidateLimit() {
    return Math.max(1, envInt("CANDIDATE_LIMIT", 5000));
  }

  /** 是否为测试环境（测试替身仅在测试层使用）。 */
  public boolean isTestProfile() {
    String profile = env("APP_PROFILE");
    return profile != null && profile.toLowerCase(Locale.ROOT).equals("test");
  }
}
