package com.chaosforge.dictaudit.ingest.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JDBC 测试替身（只在测试层）：用动态代理模拟 Connection / DatabaseMetaData / Statement / ResultSet。
 *
 * <p>可以精确制造「视图无 parent_code 列」「权限不足」「视图不存在」「连不上」等异常，
 * 不依赖真实 Oracle 实例；真实 SQL 路径另有 SQLite 内存库测试覆盖。
 */
public final class FakeJdbc {

  private FakeJdbc() {}

  /** 正常连接：预置列清单与行数据。 */
  public static Connection connection(List<String> columns, List<Map<String, String>> rows) {
    return connection(columns, rows, null);
  }

  /**
   * @param columns 视图列清单（预检用）
   * @param rows 行数据，key 为列名
   * @param queryError 非空时 executeQuery 抛该 SQLException（模拟权限/视图/连接错误）
   */
  public static Connection connection(
      List<String> columns, List<Map<String, String>> rows, String queryError) {
    List<Map<String, String>> metaRowData = columnNameRows(columns);
    Object metaData =
        Proxy.newProxyInstance(
            FakeJdbc.class.getClassLoader(),
            new Class<?>[] {java.sql.DatabaseMetaData.class},
            handler("DatabaseMetaData", (proxy, method, args) -> {
              if ("getColumns".equals(method.getName())) {
                return resultSet(metaRowData);
              }
              if ("getDatabaseProductName".equals(method.getName())) {
                return "JDBC 测试替身";
              }
              return defaultValue(method.getReturnType());
            }));
    Object statement =
        Proxy.newProxyInstance(
            FakeJdbc.class.getClassLoader(),
            new Class<?>[] {java.sql.Statement.class},
            handler("Statement", (proxy, method, args) -> {
              switch (method.getName()) {
                case "executeQuery":
                  if (queryError != null) {
                    throw new SQLException(queryError);
                  }
                  return resultSet(rows);
                case "toString":
                  return "FakeStatement";
                case "close":
                  return null;
                default:
                  return defaultValue(method.getReturnType());
              }
            }));
    return (Connection)
        Proxy.newProxyInstance(
            FakeJdbc.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            handler("Connection", (proxy, method, args) -> {
              switch (method.getName()) {
                case "getMetaData":
                  return metaData;
                case "createStatement":
                  return statement;
                case "isClosed":
                  return false;
                case "toString":
                  return "FakeConnection";
                case "close":
                  return null;
                default:
                  return defaultValue(method.getReturnType());
              }
            }));
  }

  /** @return 一行一个 COLUMN_NAME 列，供 getColumns 结果集读取 */
  private static List<Map<String, String>> columnNameRows(List<String> columns) {
    List<Map<String, String>> rows = new ArrayList<>();
    for (String column : columns) {
      Map<String, String> row = new LinkedHashMap<>();
      row.put("COLUMN_NAME", column);
      rows.add(row);
    }
    return rows;
  }

  private static ResultSet resultSet(List<Map<String, String>> rows) {
    return (ResultSet)
        Proxy.newProxyInstance(
            FakeJdbc.class.getClassLoader(),
            new Class<?>[] {ResultSet.class},
            new ResultSetHandler(rows));
  }

  private static InvocationHandler handler(String name, InvocationHandler delegate) {
    return (proxy, method, args) -> {
      try {
        return delegate.invoke(proxy, method, args);
      } catch (java.lang.reflect.InvocationTargetException e) {
        throw e.getCause();
      }
    };
  }

  /** ResultSet 代理：维护游标，支持按列名/列序取值。 */
  private static final class ResultSetHandler implements InvocationHandler {
    private final List<Map<String, String>> rows;
    private int cursor = -1;

    private ResultSetHandler(List<Map<String, String>> rows) {
      this.rows = rows;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      switch (method.getName()) {
        case "next":
          cursor++;
          return cursor < rows.size();
        case "getString":
        case "getObject":
          if (args != null && args.length == 1 && args[0] instanceof Integer) {
            int index = (Integer) args[0] - 1;
            List<String> keys = new ArrayList<>(rows.get(cursor).keySet());
            return index >= 0 && index < keys.size() ? rows.get(cursor).get(keys.get(index)) : null;
          }
          String label = args == null ? "" : String.valueOf(args[0]);
          return rows.get(cursor).get(label);
        case "getMetaData":
          return Proxy.newProxyInstance(
              FakeJdbc.class.getClassLoader(),
              new Class<?>[] {java.sql.ResultSetMetaData.class},
              (p, m, a) -> {
                if ("getColumnCount".equals(m.getName())) {
                  return rows.isEmpty() ? 0 : rows.get(0).size();
                }
                if ("getColumnLabel".equals(m.getName()) || "getColumnName".equals(m.getName())) {
                  List<String> names = new ArrayList<>(rows.get(0).keySet());
                  int index = (Integer) a[0] - 1;
                  return index >= 0 && index < names.size() ? names.get(index) : "";
                }
                return defaultValue(m.getReturnType());
              });
        case "findColumn":
          List<String> keys = new ArrayList<>(rows.get(cursor).keySet());
          return keys.indexOf(String.valueOf(args[0])) + 1;
        case "getInt":
        case "getLong":
        case "getDouble":
          return 0;
        case "wasNull":
          return false;
        case "close":
          return null;
        case "toString":
          return "FakeResultSet";
        default:
          return defaultValue(method.getReturnType());
      }
    }
  }

  private static Object defaultValue(Class<?> type) {
    if (!type.isPrimitive()) {
      return null;
    }
    if (type == boolean.class) {
      return false;
    }
    if (type == int.class) {
      return 0;
    }
    if (type == long.class) {
      return 0L;
    }
    if (type == double.class) {
      return 0.0d;
    }
    if (type == float.class) {
      return 0.0f;
    }
    if (type == short.class) {
      return (short) 0;
    }
    if (type == byte.class) {
      return (byte) 0;
    }
    if (type == char.class) {
      return '\0';
    }
    return null;
  }
}
