import { describe, expect, it } from '@ohos/hypium';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  TimelineEditorialClient
} from '@artvenn/core-network';
import { NewsStore } from '../main/ets/state/NewsStore';
import {
  flattenArticleBlocks,
  flattenArticleInlineContent
} from '../main/ets/components/BlockNoteReaderView';

export default function newsUnitTest(): void {
  describe('FeatureNewsH5Suite', () => {
    it('loads published articles with presentation filter and decodes rich BlockNote v1 document', 0, async () => {
      const transport = new InMemoryMockTransport();
      const client = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, transport);
      const store = new NewsStore(client);

      const articleId = 'article-0123456789abcdef0123456789abcdef';
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/editorial/articles?',
        statusCode: 200,
        bodyText: `{"items":[{"id":"${articleId}","presentation":"academic","title":"初唐楷法考辨","subtitle":"以欧阳询、虞世南碑刻为中心","summary":"论初唐楷书笔法演进。","section":"碑学专论","issue":"第十二期","byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z"}],"total":1,"page":1,"pageSize":12,"totalPages":1}`
      });

      const detailJson = `{"id":"${articleId}","presentation":"academic","title":"初唐楷法考辨","subtitle":null,"summary":null,"section":"碑学专论","issue":"第十二期","byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","intro":"导语文字","sections":[],"citations":[{"text":"《金石萃编》","url":"https://example.org/jinshi"}],"document":{"format":"blocknote","version":1,"blocks":[{"id":"b1","type":"heading","props":{"level":2},"content":[{"type":"text","text":"一、结体","styles":{"bold":true}}],"children":[]},{"id":"b2","type":"paragraph","props":{"lineSpacing":"relaxed"},"content":[{"type":"text","text":"参见 ","styles":{}},{"type":"link","href":"https://example.org/ref","content":[{"type":"text","text":"拓本档案","styles":{"textColor":"red"}}]},{"type":"link","href":"javascript:alert(1)","content":[{"type":"text","text":"恶意链接","styles":{}}]}],"children":[]},{"id":"b3","type":"numberedListItem","props":{"start":3},"content":[{"type":"text","text":"第三项","styles":{}}],"children":[{"id":"b3-1","type":"bulletListItem","props":{},"content":[{"type":"text","text":"子条目","styles":{"italic":true}}],"children":[]}]},{"id":"b4","type":"managedImage","props":{"refId":"img1","caption":"九成宫局部","alt":"局部","displayWidth":0.8},"children":[]},{"id":"b5","type":"catalogReference","props":{"catalogId":"cat-jiuchenggong"},"children":[]}],"references":{"img1":{"type":"catalog","catalogId":"cat-jiuchenggong","mediaId":"m1"}},"galleries":{}},"resolvedReferences":{"img1":{"type":"catalog","media":{"id":"m1","kind":"image","src":"https://media.example.org/jcg.webp","alt":"九成宫","width":1200,"height":1600}}}}`;

      transport.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/editorial/articles/${articleId}`,
        statusCode: 200,
        bodyText: detailJson
      });

      await store.setPresentationFilter('academic');
      expect(store.articles.length).assertEqual(1);
      expect(transport.recordedRequests[0].url.indexOf('presentation=academic') >= 0).assertEqual(true);

      await store.openArticle(articleId, false);
      expect(store.activeArticle !== undefined).assertEqual(true);
      const doc = store.activeArticle!.document!;
      const flat = flattenArticleBlocks(doc.blocks);
      expect(flat.length).assertEqual(6);
      expect(flat[2].listOrdinal).assertEqual(3);
      expect(flat[3].depth).assertEqual(1);

      // Unsafe javascript: link was dropped cleanly by decoder
      const runs = flattenArticleInlineContent(doc.blocks[1].content, 'b2');
      expect(runs.length).assertEqual(2);
      expect(runs[1].href).assertEqual('https://example.org/ref');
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
