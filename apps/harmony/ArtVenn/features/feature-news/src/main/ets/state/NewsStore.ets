import {
  ArticleCollectionDetail,
  ArticleCollectionSummary,
  ArticleDetail,
  ArticlePresentation,
  ArticleSummary
} from '@artvenn/core-model';
import { TimelineEditorialClient } from '@artvenn/core-network';

export type NewsPresentationFilter = 'all' | ArticlePresentation;

/**
 * H5 News, Articles, and Collections state store (`behavior-articles-and-collections`,
 * `behavior-article-reading-semantics`):
 * - Loads published Articles (`GET /v1/community/editorial/articles`) with `all/news/academic` filter.
 * - Loads published Article Collections (`GET /v1/community/editorial/collections`).
 * - Opens individual Article details (both BlockNote v1 & retained legacy sections) and Collection dossiers.
 */
@ObservedV2
export class NewsStore {
  // Articles list
  @Trace presentationFilter: NewsPresentationFilter = 'all';
  @Trace articles: ArticleSummary[] = [];
  @Trace articlesTotal: number = 0;
  @Trace articlesPage: number = 1;
  @Trace articlesTotalPages: number = 0;
  @Trace articlesLoading: boolean = false;
  @Trace articlesError: string = '';

  // Collections list
  @Trace collections: ArticleCollectionSummary[] = [];
  @Trace collectionsTotal: number = 0;
  @Trace collectionsPage: number = 1;
  @Trace collectionsTotalPages: number = 0;
  @Trace collectionsLoading: boolean = false;
  @Trace collectionsError: string = '';

  // Active full-screen Article Reader
  @Trace articleReaderOpen: boolean = false;
  @Trace activeArticleId: string = '';
  @Trace activeArticle: ArticleDetail | undefined = undefined;
  @Trace articleDetailLoading: boolean = false;
  @Trace articleDetailError: string = '';
  @Trace articleColophonOpen: boolean = false;

  // Active full-screen Collection Dossier
  @Trace collectionDetailOpen: boolean = false;
  @Trace activeCollectionId: string = '';
  @Trace activeCollection: ArticleCollectionDetail | undefined = undefined;
  @Trace collectionDetailLoading: boolean = false;
  @Trace collectionDetailError: string = '';

  private readonly client: TimelineEditorialClient;
  private articleListGen: number = 0;
  private articleDetailGen: number = 0;
  private collectionListGen: number = 0;
  private collectionDetailGen: number = 0;

  constructor(client: TimelineEditorialClient) {
    this.client = client;
  }

  hasMoreArticles(): boolean {
    return this.articlesPage < this.articlesTotalPages;
  }

  hasMoreCollections(): boolean {
    return this.collectionsPage < this.collectionsTotalPages;
  }

  async setPresentationFilter(filter: NewsPresentationFilter): Promise<void> {
    if (this.presentationFilter === filter && this.articles.length > 0) {
      return;
    }
    this.presentationFilter = filter;
    this.articles = [];
    this.articlesPage = 1;
    this.articlesTotalPages = 0;
    await this.loadArticles(true);
  }

  async loadArticles(reset: boolean): Promise<void> {
    const gen = ++this.articleListGen;
    const nextPage = reset ? 1 : this.articlesPage + 1;
    this.articlesLoading = true;
    this.articlesError = '';
    const presentation: ArticlePresentation | undefined =
      this.presentationFilter === 'all' ? undefined : this.presentationFilter;
    const res = await this.client.listPublishedArticles(nextPage, 12, presentation);
    if (gen !== this.articleListGen) {
      return;
    }
    this.articlesLoading = false;
    if (!res.ok || res.data === undefined) {
      this.articlesError = res.errorMessage ?? '近闻暂时无法载入，请稍后重试。';
      return;
    }
    this.articlesPage = res.data.page;
    this.articlesTotal = res.data.total;
    this.articlesTotalPages = res.data.totalPages;
    if (reset) {
      this.articles = res.data.items.slice();
    } else {
      const seen = new Set<string>();
      const merged: ArticleSummary[] = [];
      for (let i = 0; i < this.articles.length; i++) {
        const item = this.articles[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      for (let i = 0; i < res.data.items.length; i++) {
        const item = res.data.items[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      this.articles = merged;
    }
  }

  async loadCollections(reset: boolean): Promise<void> {
    const gen = ++this.collectionListGen;
    const nextPage = reset ? 1 : this.collectionsPage + 1;
    this.collectionsLoading = true;
    this.collectionsError = '';
    const res = await this.client.listPublishedArticleCollections(nextPage, 12);
    if (gen !== this.collectionListGen) {
      return;
    }
    this.collectionsLoading = false;
    if (!res.ok || res.data === undefined) {
      this.collectionsError = res.errorMessage ?? '专题列表暂时无法载入，请稍后重试。';
      return;
    }
    this.collectionsPage = res.data.page;
    this.collectionsTotal = res.data.total;
    this.collectionsTotalPages = res.data.totalPages;
    if (reset) {
      this.collections = res.data.items.slice();
    } else {
      const seen = new Set<string>();
      const merged: ArticleCollectionSummary[] = [];
      for (let i = 0; i < this.collections.length; i++) {
        const item = this.collections[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      for (let i = 0; i < res.data.items.length; i++) {
        const item = res.data.items[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      this.collections = merged;
    }
  }

  async openArticle(articleId: string, openColophon: boolean = false): Promise<void> {
    const gen = ++this.articleDetailGen;
    this.activeArticleId = articleId;
    this.articleReaderOpen = true;
    this.articleColophonOpen = openColophon;
    this.articleDetailLoading = true;
    this.articleDetailError = '';
    if (this.activeArticle?.id !== articleId) {
      this.activeArticle = undefined;
    }
    const res = await this.client.readPublishedArticle(articleId);
    if (gen !== this.articleDetailGen) {
      return;
    }
    this.articleDetailLoading = false;
    if (!res.ok || res.data === undefined) {
      this.articleDetailError = res.errorMessage ?? '文章内容暂时无法载入，请重试。';
      return;
    }
    this.activeArticle = res.data;
  }

  closeArticleReader(): void {
    this.articleDetailGen += 1;
    this.articleReaderOpen = false;
    this.articleColophonOpen = false;
    this.articleDetailLoading = false;
  }

  async openCollection(collectionId: string): Promise<void> {
    const gen = ++this.collectionDetailGen;
    this.activeCollectionId = collectionId;
    this.collectionDetailOpen = true;
    this.collectionDetailLoading = true;
    this.collectionDetailError = '';
    if (this.activeCollection?.id !== collectionId) {
      this.activeCollection = undefined;
    }
    const res = await this.client.readPublishedArticleCollection(collectionId);
    if (gen !== this.collectionDetailGen) {
      return;
    }
    this.collectionDetailLoading = false;
    if (!res.ok || res.data === undefined) {
      this.collectionDetailError = res.errorMessage ?? '专题内容暂时无法载入，请重试。';
      return;
    }
    this.activeCollection = res.data;
  }

  closeCollectionDetail(): void {
    this.collectionDetailGen += 1;
    this.collectionDetailOpen = false;
    this.collectionDetailLoading = false;
  }
}
