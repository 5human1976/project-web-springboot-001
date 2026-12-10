package uechi.assets;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.resource.PathResourceResolver;
import org.springframework.web.servlet.resource.ResourceResolverChain;

/**
 * 【ソースファイル名】
 * MlbAssetResourceResolver.java
 *
 * 【概要】
 * 直接画像URLに対してカタログ登録、利用確認、安全なPNG検証を適用します。
 * 許可された画像だけをPathResourceResolverのロケーション制限を通して返します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Component
public class MlbAssetResourceResolver extends PathResourceResolver {

    private static final Pattern ASSET_ID = Pattern.compile("[a-z][a-z0-9-]{0,47}");
    private static final Pattern ENTITY_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final MlbAssetsProperties properties;
    private final MlbAssetCatalogService catalogService;
    private final MlbAssetPathPolicy pathPolicy;

    /**
     * 配信ゲート、カタログ検証、共通パス・PNGポリシーを受け取ります。
     *
     * @param properties 外部画像機能の有効状態
     * @param catalogService 登録画像と利用確認状態の検証
     * @param pathPolicy ファイル安全性とPNG検証
     */
    public MlbAssetResourceResolver(MlbAssetsProperties properties, MlbAssetCatalogService catalogService,
            MlbAssetPathPolicy pathPolicy) {
        // 直接URL経路でも代表参照経路と同じ設定と画像ポリシーを利用します。
        this.properties = properties;
        this.catalogService = catalogService;
        this.pathPolicy = pathPolicy;
    }

    @Override
    protected Resource resolveResourceInternal(HttpServletRequest request, String requestPath,
            List<? extends Resource> locations, ResourceResolverChain chain) {
        // 無効状態、形式外URL、未登録・未確認画像はロケーション解決前に拒否します。
        Optional<ParsedAssetPath> parsed = parse(requestPath);
        if (!properties.isEnabled() || parsed.isEmpty() || !isConfirmed(parsed.get())) {
            return null;
        }

        // 共通ポリシーでPNG内容を検証し、許可済みロケーションからResourceを解決します。
        Optional<ResolvedImage> validated = pathPolicy.resolve(parsed.get().type(), parsed.get().entityId(),
                parsed.get().assetId());
        if (validated.isEmpty()) {
            return null;
        }
        Resource resource = super.resolveResourceInternal(request, requestPath, locations, chain);
        if (resource == null || !matchesValidatedFile(resource, validated.get().path())) {
            return null;
        }
        return resource;
    }

    @Override
    protected String resolveUrlPathInternal(String resourceUrlPath, List<? extends Resource> locations,
            ResourceResolverChain chain) {
        // URL解決時もHTTP配信と同じ登録・利用確認・PNG検証条件を要求します。
        Optional<ParsedAssetPath> parsed = parse(resourceUrlPath);
        if (!properties.isEnabled() || parsed.isEmpty() || !isConfirmed(parsed.get())) {
            return null;
        }
        if (pathPolicy.resolve(parsed.get().type(), parsed.get().entityId(), parsed.get().assetId()).isEmpty()) {
            return null;
        }
        return super.resolveUrlPathInternal(resourceUrlPath, locations, chain);
    }

    private boolean isConfirmed(ParsedAssetPath parsed) {
        // 代表指定を要求せず、要求IDに一致する登録済みCONFIRMEDロゴを確認します。
        return catalogService.findConfirmedAsset(parsed.type(), parsed.entityId(), parsed.assetId())
                .filter(entry -> entry.role() == AssetRole.LOGO).isPresent();
    }

    private Optional<ParsedAssetPath> parse(String requestPath) {
        // エンコード記号、絶対パス、バックスラッシュ、空要素を許可せず固定形だけ解析します。
        if (requestPath == null || requestPath.isBlank() || requestPath.startsWith("/")
                || requestPath.contains("\\") || requestPath.contains("%") || requestPath.contains(":")
                || requestPath.contains("//")) {
            return Optional.empty();
        }
        String[] parts = requestPath.split("/", -1);
        try {
            // MLBロゴの4要素形式を固定パターンで検査します。
            if (parts.length == 4 && "mlb".equals(parts[0]) && "logos".equals(parts[1])
                    && validAssetPath(parts[2], parts[3])) {
                return Optional.of(new ParsedAssetPath(AssetType.MLB, "mlb", parts[2]));
            }

            // リーグと球団は識別子、logos、assetId、固定PNG名の5要素形式を検査します。
            if (parts.length == 5 && ("leagues".equals(parts[0]) || "teams".equals(parts[0]))
                    && ENTITY_ID.matcher(parts[1]).matches() && "logos".equals(parts[2])
                    && validAssetPath(parts[3], parts[4])) {
                AssetType type = "leagues".equals(parts[0]) ? AssetType.LEAGUE : AssetType.TEAM;
                Long.parseLong(parts[1]);
                return Optional.of(new ParsedAssetPath(type, parts[1], parts[3]));
            }
        } catch (NumberFormatException exception) {
            // 数値範囲外の識別子を許可しません。
            return Optional.empty();
        }
        return Optional.empty();
    }

    private boolean validAssetPath(String assetId, String fileName) {
        // ファイル名とassetIdの形式を固定し、PNG以外や不正なパス要素を拒否します。
        return ASSET_ID.matcher(assetId).matches() && "primary.png".equals(fileName);
    }

    private boolean matchesValidatedFile(Resource resource, Path validatedPath) {
        // PathResourceResolverの結果が事前検証済みファイルと同一であることを確認します。
        try {
            Path resolvedPath = resource.getFile().toPath().toRealPath();
            return resolvedPath.equals(validatedPath.toRealPath());
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }

    private record ParsedAssetPath(AssetType type, String entityId, String assetId) {
    }
}
