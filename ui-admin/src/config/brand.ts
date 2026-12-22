/**
 * 集中化品牌配置。
 *
 * 所有页面标题、Logo 文本、页脚版权和官网跳转均从此文件读取，
 * 避免品牌标识硬编码散落全仓，便于后期一键替换。
 */
export interface BrandConfig {
  name: string;
  subtitleZh: string;
  subtitleEn: string;
  homepage: string;
  githubUrl: string;
  docsUrl: string;
  /**
   * 控制是否展示开源仓库与官方文档入口。
   * 开源演示站与本地体验默认开启；企业白标私有化部署可通过环境变量
   * `VITE_SHOW_COMMUNITY_LINKS=false` 一键关闭，无需修改页面源码。
   */
  showCommunityLinks: boolean;
  specVersion: string;
  copyright: string;
}

export const BRAND_CONFIG: BrandConfig = {
  name: import.meta.env.VITE_BRAND_NAME || 'BootFather',
  subtitleZh: import.meta.env.VITE_BRAND_SUBTITLE_ZH || 'AI 应用开发底座与模板平台',
  subtitleEn: import.meta.env.VITE_BRAND_SUBTITLE_EN || 'AI-Native Enterprise Application Scaffold',
  homepage: import.meta.env.VITE_BRAND_HOMEPAGE || 'https://bootfather.com',
  githubUrl: import.meta.env.VITE_BRAND_GITHUB_URL || 'https://github.com/liyupi/bootfather',
  docsUrl: import.meta.env.VITE_BRAND_DOCS_URL || 'https://bootfather.com/docs',
  showCommunityLinks: import.meta.env.VITE_SHOW_COMMUNITY_LINKS !== 'false',
  specVersion: '1.2.0',
  copyright: import.meta.env.VITE_BRAND_COPYRIGHT || 'Copyright (c) 2026 BootFather Contributors',
};
