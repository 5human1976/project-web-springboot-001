package uechi.assets;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 【ソースファイル名】
 * MlbAssetWebConfiguration.java
 *
 * 【概要】
 * 外部画像用ResourceHandler、検証Resolver、再検証キャッシュ方針を登録します。
 * 拒否応答にはno-storeを設定し、通常起動時の無効状態はResolverで維持します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Configuration
public class MlbAssetWebConfiguration implements WebMvcConfigurer {

    private final ObjectProvider<MlbAssetsProperties> propertiesProvider;
    private final ObjectProvider<MlbAssetResourceResolver> resolverProvider;

    /**
     * 外部画像設定と検証済みResourceResolverを受け取ります。
     *
     * @param propertiesProvider 外部画像管理ルートのProvider
     * @param resolverProvider 登録情報とPNGを検証するResolverのProvider
     */
    public MlbAssetWebConfiguration(ObjectProvider<MlbAssetsProperties> propertiesProvider,
            ObjectProvider<MlbAssetResourceResolver> resolverProvider) {
        // 配信先とアクセス判定を構成クラスへまとめます。
        this.propertiesProvider = propertiesProvider;
        this.resolverProvider = resolverProvider;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // MVCスライステストなど外部画像Beanがない構成では画像Handlerを登録しません。
        MlbAssetsProperties properties = propertiesProvider.getIfAvailable();
        MlbAssetResourceResolver assetResourceResolver = resolverProvider.getIfAvailable();
        if (properties == null || assetResourceResolver == null) {
            return;
        }

        // 安全性未確認時は存在しないクラスパスロケーションを使い、配信先を空にします。
        String imageLocation = properties.isEnabled() && properties.getRoot() != null
                ? properties.getRoot().resolve("images").toUri().toString()
                : "classpath:/__mlb_assets_disabled__/";

        // Resource chainのキャッシュを無効にし、標準Last-Modified再検証を設定します。
        registry.addResourceHandler("/assets/images/**")
                .addResourceLocations(imageLocation)
                .setOptimizeLocations(false)
                .setCacheControl(CacheControl.noCache().cachePrivate().mustRevalidate())
                .setUseLastModified(true)
                .resourceChain(false)
                .addResolver(assetResourceResolver);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 外部画像Handlerを構成しないMVCスライステストでは専用Interceptorも登録しません。
        if (propertiesProvider.getIfAvailable() == null || resolverProvider.getIfAvailable() == null) {
            return;
        }

        // 画像URLの応答は拒否時を含めてno-storeで開始し、成功応答はResourceHandlerが再検証設定へ置換します。
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                    HttpServletResponse response, Object handler) {
                // 拒否応答をキャッシュさせないようにno-storeを先に設定します。
                response.setHeader("Cache-Control", "no-store");
                return true;
            }
        }).addPathPatterns("/assets/images/**");
    }
}
