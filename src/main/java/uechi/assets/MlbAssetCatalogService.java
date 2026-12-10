package uechi.assets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbAssetCatalogService.java
 *
 * 【概要】
 * 外部JSONからMLB、リーグ、球団の画像管理カタログを読み取り検証します。
 * 代表画像候補と利用確認状態を判定しますが、画像配信やURL生成は行いません。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbAssetCatalogService {

    private static final Logger logger = LoggerFactory.getLogger(MlbAssetCatalogService.class);
    private static final int MAX_JSON_BYTES = 262_144;
    private static final String REQUEST_CACHE_KEY = MlbAssetCatalogService.class.getName() + ".catalogs";
    private static final Pattern ASSET_ID_PATTERN = Pattern.compile("[a-z][a-z0-9-]{0,47}");

    private final MlbAssetsProperties properties;
    private final JsonMapper strictJsonMapper;

    /**
     * 外部設定と共有JsonMapperを受け取り、重複プロパティ検出を有効にした専用読み取りMapperを用意します。
     *
     * @param properties 外部画像管理ルートの設定と検証機能
     * @param jsonMapper MLB API処理と共有するJsonMapper
     */
    public MlbAssetCatalogService(MlbAssetsProperties properties, JsonMapper jsonMapper) {
        // 画像管理専用Mapperを再構築し、共有Mapperの設定は変更しません。
        this.properties = properties;
        this.strictJsonMapper = jsonMapper.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    }

    /**
     * 指定エンティティのカタログを読み取り、同一HTTPリクエスト内の結果を再利用します。
     * HTTPリクエストがないテスト環境ではキャッシュせずに読み取ります。
     *
     * @param type MLB、リーグ、球団の種別
     * @param entityId 要求するエンティティ識別子
     * @return 検証済みカタログまたは安全な失敗分類
     */
    public CatalogReadResult readCatalog(AssetType type, String entityId) {
        // 許可された種別と正規化済み識別子を確認し、読み取り対象を限定します。
        String canonicalId = canonicalEntityId(type, entityId);
        if (canonicalId == null) {
            return new CatalogReadResult(null, "INVALID_IDENTIFIER");
        }

        // リクエスト属性がない場合は共有状態を作らず、そのまま一度だけ読み取ります。
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (requestAttributes == null) {
            return loadCatalog(type, canonicalId);
        }

        // 現在のリクエストに属するMapだけを使い、成功・不存在・不正の結果を再利用します。
        @SuppressWarnings("unchecked")
        Map<String, CatalogReadResult> cache = (Map<String, CatalogReadResult>) requestAttributes
                .getAttribute(REQUEST_CACHE_KEY, RequestAttributes.SCOPE_REQUEST);
        if (cache == null) {
            cache = new ConcurrentHashMap<>();
            requestAttributes.setAttribute(REQUEST_CACHE_KEY, cache, RequestAttributes.SCOPE_REQUEST);
        }
        String cacheKey = type.name() + ":" + canonicalId;
        return cache.computeIfAbsent(cacheKey, key -> loadCatalog(type, canonicalId));
    }

    /**
     * 指定roleの代表レコードが一意で利用確認済みの場合に限り、そのレコードを返します。
     * この結果はメタデータ上の候補判定であり、画像ファイルの配信許可を意味しません。
     *
     * @param type エンティティ種別
     * @param entityId エンティティ識別子
     * @param role 画像の役割
     * @return 一意で利用確認済みの代表レコード。条件を満たさない場合は空
     */
    public Optional<AssetEntry> findRepresentative(AssetType type, String entityId, AssetRole role) {
        // カタログ全体が有効でない場合は代表画像候補を返しません。
        CatalogReadResult result = readCatalog(type, entityId);
        if (!result.isSuccess() || role == null) {
            return Optional.empty();
        }

        // 対象roleの全レコードから代表指定を数え、欠損や複数指定を拒否します。
        List<AssetEntry> representatives = result.catalog().assets().stream()
                .filter(entry -> entry.role() == role && Boolean.TRUE.equals(entry.representative()))
                .toList();
        if (representatives.size() != 1) {
            return Optional.empty();
        }

        // 利用確認済みの代表だけをメタデータ候補として返します。
        AssetEntry representative = representatives.get(0);
        if (!"CONFIRMED".equals(representative.usage().status())) {
            return Optional.empty();
        }
        return Optional.of(representative);
    }

    /**
     * 指定したassetIdが有効なカタログに登録され、利用確認済みである場合にレコードを返します。
     * 代表指定の有無は問わず、直接画像URLの配信可否判定に利用します。
     *
     * @param type エンティティ種別
     * @param entityId エンティティ識別子
     * @param assetId 画像レコード識別子
     * @return 登録済みかつ利用確認済みのレコード。条件を満たさない場合は空
     */
    public Optional<AssetEntry> findConfirmedAsset(AssetType type, String entityId, String assetId) {
        // 有効なカタログの中から識別子が一致する画像レコードを探します。
        CatalogReadResult result = readCatalog(type, entityId);
        if (!result.isSuccess() || assetId == null) {
            return Optional.empty();
        }

        // 代表画像に限定せず、利用確認済みの登録画像だけを配信候補として返します。
        return result.catalog().assets().stream()
                .filter(entry -> entry.assetId().equals(assetId))
                .filter(entry -> "CONFIRMED".equals(entry.usage().status()))
                .findFirst();
    }

    private CatalogReadResult loadCatalog(AssetType type, String entityId) {
        // 設定ルートが利用できない状態を通常の読み取り失敗として扱います。
        if (properties.getRoot() == null) {
            return failure("ROOT_UNAVAILABLE");
        }
        try {
            // 種別ごとの固定ディレクトリ構成だけを許可し、ファイルを安全に解決します。
            Path file = properties.resolveAssetInformationFile(relativeFile(type, entityId));
            long size = Files.size(file);
            if (size > MAX_JSON_BYTES) {
                return failure("SIZE_LIMIT");
            }

            // ファイルを開いた後も読み取り量を制限し、UTF-8として厳密に復号します。
            byte[] bytes = readBounded(file);
            String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            JsonNode root;
            // 2つ目のJSON値など、ルート値の後ろに続く内容も構文不正として拒否します。
            try (JsonParser parser = strictJsonMapper.createParser(json)) {
                root = strictJsonMapper.readTree(parser);
                if (root == null || parser.nextToken() != null) {
                    return failure("INVALID_JSON");
                }
            }

            // JSONの構造・型・業務ルールを検証してカタログへ変換します。
            return new CatalogReadResult(parseCatalog(root, type, entityId), null);
        } catch (IOException | RuntimeException exception) {
            // パス、JSON本文、例外詳細を出さずに安全な失敗分類だけを記録します。
            String category = classifyFailure(exception);
            if (!"NOT_FOUND".equals(category) && !"ROOT_UNAVAILABLE".equals(category)) {
                logger.warn("外部画像管理JSONを読み取れません。種別={} 識別子={} 原因分類={}", type, entityId, category);
            }
            return failure(category);
        }
    }

    private byte[] readBounded(Path file) throws IOException {
        // NOFOLLOW_LINKSで開き、読み取り中にも256KiBの上限を適用します。
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_JSON_BYTES) {
                    throw new SizeLimitException();
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private AssetCatalog parseCatalog(JsonNode node, AssetType requestedType, String requestedId) {
        // ルート要素、スキーマ版、種別、識別子、配列を厳密なJSON型で検証します。
        requireObject(node);
        int schemaVersion = requiredInteger(node, "schemaVersion", 1, 1);
        AssetType entityType = enumValue(AssetType.class, requiredText(node, "entityType", 1, 16));
        String entityId = requiredEntityId(node.get("entityId"), entityType);
        if (entityType != requestedType || !entityId.equals(requestedId)) {
            throw new InvalidCatalogException("ENTITY_MISMATCH");
        }
        JsonNode assetsNode = required(node, "assets");
        if (!assetsNode.isArray()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }

        // 各レコードを検証し、識別子が重複しないカタログを作成します。
        List<AssetEntry> assets = new ArrayList<>();
        Set<String> identifiers = new HashSet<>();
        for (JsonNode assetNode : assetsNode) {
            AssetEntry entry = parseEntry(assetNode, entityType);
            if (!identifiers.add(entry.assetId())) {
                throw new InvalidCatalogException("DUPLICATE_ASSET_ID");
            }
            assets.add(entry);
        }
        return new AssetCatalog(schemaVersion, entityType, entityId, assets);
    }

    private AssetEntry parseEntry(JsonNode node, AssetType entityType) {
        // 画像レコードの必須項目と初期対応roleを検証します。
        requireObject(node);
        String assetId = requiredText(node, "assetId", 1, 48);
        if (!ASSET_ID_PATTERN.matcher(assetId).matches()) {
            throw new InvalidCatalogException("INVALID_ASSET_ID");
        }
        AssetRole role = enumValue(AssetRole.class, requiredText(node, "role", 1, 16));
        if (role != AssetRole.LOGO || (entityType != AssetType.MLB && entityType != AssetType.LEAGUE
                && entityType != AssetType.TEAM)) {
            throw new InvalidCatalogException("INVALID_ROLE");
        }
        String displayName = requiredText(node, "displayName", 1, 120);
        String description = nullableText(node, "description", 1000);
        Boolean representative = requiredBoolean(node, "representative");
        Integer displayOrder = requiredInteger(node, "displayOrder", 0, Integer.MAX_VALUE);
        Integer season = nullableInteger(node, "season", 1, Integer.MAX_VALUE);
        String category = nullableText(node, "category", 80);
        if (season != null || category != null) {
            throw new InvalidCatalogException("UNSUPPORTED_LOGO_METADATA");
        }
        AssetUsage usage = parseUsage(required(node, "usage"));
        return new AssetEntry(assetId, role, displayName, description, representative, displayOrder, season,
                category, usage);
    }

    private AssetUsage parseUsage(JsonNode node) {
        // 利用情報の各必須キーを確認し、nullable項目と日付を明示的に解析します。
        requireObject(node);
        String status = requiredText(node, "status", 1, 20);
        if (!"UNCONFIRMED".equals(status) && !"CONFIRMED".equals(status)) {
            throw new InvalidCatalogException("INVALID_USAGE_STATUS");
        }
        String sourceName = requiredText(node, "sourceName", 1, 200);
        String sourceUrl = nullableText(node, "sourceUrl", 2048);
        if (sourceUrl != null) {
            URI uri = URI.create(sourceUrl);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new InvalidCatalogException("INVALID_SOURCE_URL");
            }
        }
        LocalDate acquiredOn = nullableDate(node, "acquiredOn");
        String terms = requiredText(node, "terms", 1, 2000);
        LocalDate checkedOn = nullableDate(node, "checkedOn");
        String internalNote = nullableText(node, "internalNote", 2000);
        if ("CONFIRMED".equals(status) && (acquiredOn == null || checkedOn == null)) {
            throw new InvalidCatalogException("CONFIRMATION_FIELDS_MISSING");
        }
        return new AssetUsage(status, sourceName, sourceUrl, acquiredOn, terms, checkedOn, internalNote);
    }

    private String requiredEntityId(JsonNode node, AssetType type) {
        // MLBは固定文字列、リーグと球団は正の整数として識別子を確認します。
        if (type == AssetType.MLB) {
            if (node == null || !node.isString() || !"mlb".equals(node.asString())) {
                throw new InvalidCatalogException("INVALID_ENTITY_ID");
            }
            return "mlb";
        }
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0) {
            throw new InvalidCatalogException("INVALID_ENTITY_ID");
        }
        return Long.toString(node.asLong());
    }

    private JsonNode required(JsonNode object, String name) {
        // キーの欠損と明示的なnullを区別するため、存在と値の両方を確認します。
        JsonNode value = object.get(name);
        if (value == null || value.isNull()) {
            throw new InvalidCatalogException("REQUIRED_FIELD_MISSING");
        }
        return value;
    }

    private void requireObject(JsonNode node) {
        // 配列やnullをJSONオブジェクトとして誤認しないように確認します。
        if (node == null || !node.isObject()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }
    }

    private String requiredText(JsonNode object, String name, int minimum, int maximum) {
        // 文字列型を厳密に要求し、前後空白を除いた文字数範囲を検査します。
        JsonNode value = required(object, name);
        if (!value.isString()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }
        String text = value.asString();
        if (text.isBlank() || text.length() < minimum || text.length() > maximum) {
            throw new InvalidCatalogException("INVALID_LENGTH");
        }
        return text;
    }

    private String nullableText(JsonNode object, String name, int maximum) {
        // nullable文字列はキーの存在を要求し、nullまたは上限内の文字列だけを受け入れます。
        JsonNode value = object.get(name);
        if (value == null) {
            throw new InvalidCatalogException("REQUIRED_FIELD_MISSING");
        }
        if (value.isNull()) {
            return null;
        }
        if (!value.isString() || value.asString().length() > maximum) {
            throw new InvalidCatalogException("INVALID_TYPE_OR_LENGTH");
        }
        return value.asString();
    }

    private Boolean requiredBoolean(JsonNode object, String name) {
        // Booleanノードのみを受け入れ、文字列や数値の暗黙変換を拒否します。
        JsonNode value = required(object, name);
        if (!value.isBoolean()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }
        return value.asBoolean();
    }

    private Integer requiredInteger(JsonNode object, String name, int minimum, int maximum) {
        // 整数ノードのみを受け入れ、値域を確認します。
        JsonNode value = required(object, name);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }
        int number = value.asInt();
        if (number < minimum || number > maximum) {
            throw new InvalidCatalogException("VALUE_OUT_OF_RANGE");
        }
        return number;
    }

    private Integer nullableInteger(JsonNode object, String name, int minimum, int maximum) {
        // nullable整数もキーの存在を要求し、nullまたは値域内整数を受け入れます。
        JsonNode value = object.get(name);
        if (value == null) {
            throw new InvalidCatalogException("REQUIRED_FIELD_MISSING");
        }
        if (value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new InvalidCatalogException("INVALID_TYPE");
        }
        int number = value.asInt();
        if (number < minimum || number > maximum) {
            throw new InvalidCatalogException("VALUE_OUT_OF_RANGE");
        }
        return number;
    }

    private LocalDate nullableDate(JsonNode object, String name) {
        // nullable日付をISO形式で解析し、形式不正はカタログ全体の無効として扱います。
        String value = nullableText(object, name, 10);
        if (value == null) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (!date.toString().equals(value)) {
                throw new InvalidCatalogException("INVALID_DATE");
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw new InvalidCatalogException("INVALID_DATE");
        }
    }

    private <T extends Enum<T>> T enumValue(Class<T> enumType, String value) {
        // 大文字の定義値だけを受け入れ、未知の種別や役割を拒否します。
        try {
            return Enum.valueOf(enumType, value);
        } catch (IllegalArgumentException exception) {
            throw new InvalidCatalogException("UNKNOWN_ENUM_VALUE");
        }
    }

    private String canonicalEntityId(AssetType type, String value) {
        // MLBの固定識別子と正の整数IDを正規化し、パス要素への不正入力を防ぎます。
        if (type == null || value == null) {
            return null;
        }
        if (type == AssetType.MLB) {
            return "mlb".equals(value) ? value : null;
        }
        try {
            long id = Long.parseLong(value);
            return id > 0 && Long.toString(id).equals(value) ? value : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private String relativeFile(AssetType type, String entityId) {
        // 許可された3種別だけを固定された管理情報ファイルへ対応付けます。
        return switch (type) {
            case MLB -> "mlb/logos.json";
            case LEAGUE -> "leagues/" + entityId + ".json";
            case TEAM -> "teams/" + entityId + ".json";
        };
    }

    private CatalogReadResult failure(String code) {
        // 失敗理由を機密情報を含まない固定分類として返します。
        return new CatalogReadResult(null, code);
    }

    private String classifyFailure(Exception exception) {
        // 例外型からログに出してよい固定分類だけを選びます。
        if (exception instanceof SizeLimitException) {
            return "SIZE_LIMIT";
        }
        if (exception instanceof InvalidCatalogException invalid) {
            return invalid.code;
        }
        if (exception instanceof CharacterCodingException) {
            return "INVALID_UTF8";
        }
        if (exception instanceof java.nio.file.NoSuchFileException) {
            return "NOT_FOUND";
        }
        if (exception instanceof tools.jackson.core.JacksonException) {
            return "INVALID_JSON";
        }
        return "READ_OR_VALIDATION_FAILURE";
    }

    private static final class InvalidCatalogException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;

        private InvalidCatalogException(String code) {
            // 例外メッセージへ外部データを含めず、固定分類だけを保持します。
            super(code);
            this.code = code;
        }
    }

    private static final class SizeLimitException extends IOException {
        private static final long serialVersionUID = 1L;
    }
}
