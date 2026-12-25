import { describe, expect, it } from '@ohos/hypium';
import { SessionCredential } from '@artvenn/core-model';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  TimelineEditorialClient
} from '@artvenn/core-network';
import { NewsStore } from '../main/ets/state/NewsStore';
import {
  computeArticleCropPlacement,
  flattenArticleBlocks,
  flattenArticleInlineContent
} from '../main/ets/components/BlockNoteReaderView';

export default function newsUnitTest(): void {
  describe('FeatureNewsH5Suite', () => {
    it('loads published articles with session bearer, external http/https links, backgroundColor, and crop placement', 0, async () => {
      const transport = new InMemoryMockTransport();
      const sess = new SessionCredential('u-reader', 'sess-news-1');
      const client = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => sess);
      const store = new NewsStore(client);

      const articleId = 'article-0123456789abcdef0123456789abcdef';
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/editorial/articles?',
        statusCode: 200,
        bodyText: `{"items":[{"id":"${articleId}","presentation":"academic","title":"初唐楷法考辨","subtitle":"以欧阳询、虞世南碑刻为中心","summary":"论初唐楷书笔法演进。","section":"碑学专论","issue":"第十二期","byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z"}],"total":1,"page":1,"pageSize":12,"totalPages":1}`
      });

      const detailJson = `{"id":"${articleId}","presentation":"academic","title":"初唐楷法考辨","subtitle":null,"summary":null,"section":"碑学专论","issue":"第十二期","byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","intro":"导语文字","sections":[],"citations":[{"text":"《金石萃编》","url":"http://archive.example.org/jinshi"}],"document":{"format":"blocknote","version":1,"blocks":[{"id":"b1","type":"heading","props":{"level":2},"content":[{"type":"text","text":"一、结体","styles":{"bold":true,"backgroundColor":"red"}}],"children":[]},{"id":"b2","type":"paragraph","props":{"lineSpacing":"relaxed"},"content":[{"type":"text","text":"参见 ","styles":{}},{"type":"link","href":"http://archive.example.org/ref","content":[{"type":"text","text":"拓本档案","styles":{"textColor":"red"}}]},{"type":"link","href":"javascript:alert(1)","content":[{"type":"text","text":"恶意链接","styles":{}}]}],"children":[]},{"id":"b3","type":"numberedListItem","props":{"start":3},"content":[{"type":"text","text":"第三项","styles":{}}],"children":[{"id":"b3-1","type":"bulletListItem","props":{},"content":[{"type":"text","text":"子条目","styles":{"italic":true}}],"children":[]}]},{"id":"b4","type":"managedImage","props":{"refId":"img1","caption":"九成宫局部","alt":"局部","displayWidth":0.8,"cropX":0.05,"cropY":0.05,"cropWidth":0.25,"cropHeight":0.25},"children":[]},{"id":"b5","type":"catalogReference","props":{"catalogId":"cat-jiuchenggong"},"children":[]}],"references":{"img1":{"type":"catalog","catalogId":"cat-jiuchenggong","mediaId":"m1"}},"galleries":{}},"resolvedReferences":{"img1":{"type":"catalog","media":{"id":"m1","kind":"image","src":"https://media.example.org/jcg.webp","alt":"九成宫","width":1200,"height":1600}}}}`;

      transport.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/editorial/articles/${articleId}`,
        statusCode: 200,
        bodyText: detailJson
      });

      await store.setPresentationFilter('academic');
      expect(store.articles.length).assertEqual(1);
      expect(transport.recordedRequests[0].url.indexOf('presentation=academic') >= 0).assertEqual(true);
      expect(transport.recordedRequests[0].headers['Authorization']).assertEqual(sess.authorizationHeaderValue());

      await store.openArticle(articleId, false);
      expect(store.activeArticle !== undefined).assertEqual(true);
      // External http:// citation preserved
      expect(store.activeArticle!.citations[0].url).assertEqual('http://archive.example.org/jinshi');

      const doc = store.activeArticle!.document!;
      const flat = flattenArticleBlocks(doc.blocks);
      expect(flat.length).assertEqual(6);
      expect(flat[2].listOrdinal).assertEqual(3);
      expect(flat[3].depth).assertEqual(1);

      // Highlight backgroundColor preserved
      const hRuns = flattenArticleInlineContent(doc.blocks[0].content, 'b1');
      expect(hRuns[0].backgroundColor).assertEqual('red');

      // Contract-valid external http:// link preserved, javascript: link dropped
      const runs = flattenArticleInlineContent(doc.blocks[1].content, 'b2');
      expect(runs.length).assertEqual(2);
      expect(runs[1].href).assertEqual('http://archive.example.org/ref');

      // Same-aspect detail crop geometry uses cropX/cropY/cropWidth/cropHeight faithfully
      const placement = computeArticleCropPlacement(1.0, 0.05, 0.05, 0.25, 0.25);
      expect(placement.hasCrop).assertEqual(true);
      expect(Math.round(placement.imageWidthPercent)).assertEqual(400);
      expect(Math.round(placement.imageHeightPercent)).assertEqual(400);
      expect(Math.round(placement.offsetXPercent)).assertEqual(-20);
      expect(Math.round(placement.offsetYPercent)).assertEqual(-20);

      // Unclamped naturalAspect preserves exact 1:1 proportions on wide handscrolls (5.0) & tall steles (0.25)!
      const scrollSquareCrop = computeArticleCropPlacement(4000 / 800, 0.1, 0, 0.2, 1.0);
      expect(Math.round(scrollSquareCrop.aspectRatio * 100)).assertEqual(100);
      const steleSquareCrop = computeArticleCropPlacement(1000 / 4000, 0, 0.25, 1.0, 0.25);
      expect(Math.round(steleSquareCrop.aspectRatio * 100)).assertEqual(100);
    });

    it('loads published collections and ordered article + catalog members', 0, async () => {
      const transport = new InMemoryMockTransport();
      const client = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, transport);
      const store = new NewsStore(client);
      const colId = 'collection-0123456789abcdef0123456789abcdef';

      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/editorial/collections?',
        statusCode: 200,
        bodyText: `{"items":[{"id":"${colId}","title":"初唐四家专题","subtitle":"欧虞褚薛碑刻合辑","summary":"收录初唐四家代表作与论文。","category":"专题汇编","issue":"第一辑","cover":null,"memberTotal":2,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z"}],"total":1,"page":1,"pageSize":12,"totalPages":1}`
      });

      transport.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/editorial/collections/${colId}`,
        statusCode: 200,
        bodyText: `{"id":"${colId}","title":"初唐四家专题","subtitle":null,"summary":null,"category":"专题汇编","issue":"第一辑","cover":null,"memberTotal":2,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","members":[{"kind":"catalog","position":1,"record":{"id":"cat-1","kind":"inscription","title":"九成宫醴泉铭","aliases":[],"periodLabel":"唐"}},{"kind":"article","position":0,"article":{"id":"article-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","presentation":"news","title":"初唐楷法导读","subtitle":null,"summary":null,"section":null,"issue":null,"byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z"}}]}`
      });

      await store.loadCollections(true);
      expect(store.collections.length).assertEqual(1);
      await store.openCollection(colId);
      expect(store.activeCollection?.members.length).assertEqual(2);
      // Sorted by ascending position
      expect(store.activeCollection?.members[0].kind).assertEqual('article');
      expect(store.activeCollection?.members[1].kind).assertEqual('catalog');
    });
  });
}
