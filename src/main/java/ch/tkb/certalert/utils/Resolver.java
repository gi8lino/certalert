package ch.tkb.certalert.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.ini4j.Ini;
import org.tomlj.Toml;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

/**
 * Utility for resolving dynamic values from environment variables, plain files, or structured
 * configuration formats such as JSON, YAML, INI, Properties, and TOML.
 *
 * <p>Supported formats:
 *
 * <ul>
 *   <li>{@code env:VAR_NAME}
 *   <li>{@code file:/path/to/file.txt}
 *   <li>{@code file:/path/to/file.txt//key}
 *   <li>{@code json:/path/to/file.json//path.to.value}
 *   <li>{@code yaml:/path/to/file.yaml//path.to.value}
 *   <li>{@code ini:/path/to/file.ini//Section.Key}
 *   <li>{@code properties:/path/to/file.properties//key}
 *   <li>{@code toml:/path/to/file.toml//servers.0.host}
 * </ul>
 */
public final class Resolver {

  /** Parser for JSON value sources. */
  private static final ObjectMapper jsonMapper = new ObjectMapper();

  /** Parser for YAML value sources. */
  private static final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

  private Resolver() {
    // Utility class; prevent instantiation
  }

  /** Resolves a value from an environment variable, file, or structured config format. */
  public static String resolve(String rawValue) {
    if (rawValue == null) {
      return null;
    }

    int separator = rawValue.indexOf(':');
    if (separator < 0) {
      return rawValue;
    }

    String scheme = rawValue.substring(0, separator);
    String spec = rawValue.substring(separator + 1);
    return switch (scheme) {
      case "env" -> System.getenv(spec);
      case "file", "json", "yaml", "ini", "properties", "toml" -> resolveFile(scheme, spec);
      default -> rawValue;
    };
  }

  /** Splits the file reference once and keeps parser details out of public errors. */
  private static String resolveFile(String scheme, String spec) {
    int separator = spec.indexOf("//");
    String file = separator < 0 ? spec : spec.substring(0, separator);
    String key = separator < 0 ? "" : spec.substring(separator + 2);
    Path path = Path.of(file).toAbsolutePath().normalize();

    try {
      return switch (scheme) {
        case "file" -> key.isBlank() ? Files.readString(path).trim() : readKeyFromFile(path, key);
        case "json" -> readTree(path, key, jsonMapper);
        case "yaml" -> readTree(path, key, yamlMapper);
        case "ini" -> readIni(path, key);
        case "properties" -> readProperties(path, key);
        case "toml" -> readToml(path, key);
        default -> throw new IllegalArgumentException("Unsupported file format");
      };
    } catch (IOException error) {
      throw new IllegalStateException("Failed to read " + scheme + " file: " + path, error);
    }
  }

  /** Numeric segments index arrays only, so object keys may also be numbers. */
  private static String readTree(Path path, String key, ObjectMapper mapper) throws IOException {
    try (BufferedReader reader = Files.newBufferedReader(path)) {
      JsonNode node = mapper.readTree(reader);
      if (node == null || node.isMissingNode()) {
        throw new IllegalArgumentException("Empty document: " + path);
      }
      if (key.isBlank()) {
        return node.toString();
      }

      for (String part : key.split("\\.", -1)) {
        node = node.isArray() ? node.get(Integer.parseInt(part)) : node.get(part);
        if (node == null) {
          throw new IllegalArgumentException("Path not found: " + key);
        }
      }
      return node.isValueNode() ? node.asText() : node.toString();
    }
  }

  /** Reads a section and key without splitting dots inside the key. */
  private static String readIni(Path path, String key) throws IOException {
    int dot = key.indexOf('.');
    if (dot <= 0 || dot == key.length() - 1) {
      throw new IllegalArgumentException("INI key must be in the format Section.Key");
    }

    try (BufferedReader reader = Files.newBufferedReader(path)) {
      Ini ini = new Ini(reader);
      String value = ini.get(key.substring(0, dot), key.substring(dot + 1));
      if (value == null) {
        throw new IllegalArgumentException("Key not found in INI file: " + key);
      }
      return value.trim();
    }
  }

  /** Reads a Java properties file with its standard byte encoding. */
  private static String readProperties(Path path, String key) throws IOException {
    if (key.isBlank()) {
      throw new IllegalArgumentException(
          "Properties path must be in the format properties:/file.properties//key");
    }

    try (InputStream input = Files.newInputStream(path)) {
      Properties properties = new Properties();
      properties.load(input);
      String value = properties.getProperty(key);
      if (value == null) {
        throw new IllegalArgumentException("Key not found in .properties file: " + key);
      }
      return value.trim();
    }
  }

  /** Rejects partial parse results before selecting a TOML value. */
  private static String readToml(Path path, String key) throws IOException {
    if (key.isBlank()) {
      throw new IllegalArgumentException(
          "TOML path must be in the format toml:/file.toml//key.path");
    }
    TomlParseResult result = Toml.parse(path);
    if (result.hasErrors()) {
      throw new IllegalArgumentException("Invalid TOML file: " + path);
    }

    Object current = result;
    for (String part : key.split("\\.", -1)) {
      current =
          switch (current) {
            case TomlTable table -> table.get(part);
            case org.tomlj.TomlArray array -> arrayValue(array, part);
            default -> throw new IllegalArgumentException("Unsupported TOML path segment: " + part);
          };
      if (current == null) {
        throw new IllegalArgumentException("Key not found in TOML file: " + key);
      }
    }
    return current.toString();
  }

  /** Validates an array index before accessing TOML data. */
  private static Object arrayValue(org.tomlj.TomlArray array, String part) {
    int index = Integer.parseInt(part);
    if (index < 0 || index >= array.size()) {
      throw new IllegalArgumentException("Index out of bounds in TOML array: " + part);
    }
    return array.get(index);
  }

  /** Reads a single key from a plain key=value file. */
  private static String readKeyFromFile(Path path, String key) throws IOException {
    try (BufferedReader reader = Files.newBufferedReader(path)) {
      String line;
      while ((line = reader.readLine()) != null) {
        String[] pair = line.split("=", 2);
        if (pair.length == 2 && pair[0].trim().equals(key)) {
          return pair[1].trim();
        }
      }
    }
    throw new RuntimeException("Key '" + key + "' not found in file: " + path);
  }
}
