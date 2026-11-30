/* global document, window, fetch, crypto, IntersectionObserver, URL */
"use strict";
// The review page. It shows what the manifest says and sends every correction as an operation to
// /api/grouping/commit; nothing here edits data on its own.
(() => {
  const $ = (id) => document.getElementById(id);
  const elem = (tag, cls, text) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text !== undefined) node.textContent = String(text);
    return node;
  };
  const option = (value, text) =>
    Object.assign(elem("option", "", text), { value });
  const newId = () => crypto.randomUUID();
  // A batch has thousands of photos. A thumbnail is asked for only when it comes near the screen, so the
  // photo being read is never queued behind pictures nobody is looking at.
  const watcher = new IntersectionObserver(
    (entries) => {
      for (const entry of entries)
        if (entry.isIntersecting) {
          entry.target.src = entry.target.dataset.src;
          watcher.unobserve(entry.target);
        }
    },
    { rootMargin: "400px" },
  );
  const thumb = (index, alt) => {
    const image = elem("img");
    image.alt = alt || "#" + index;
    image.decoding = "async";
    image.dataset.src = "/thumb/" + index;
    watcher.observe(image);
    return image;
  };
  window.artvennThumb = thumb;

  let data = null;
  let photos = new Map();
  let groups = new Map();
  let haystacks = new Map();
  let selected = null;
  let currentIndex = null;
  let filtered = [];
  let info = "image";
  let scale = 1;
  let busy = false;
  const expanded = new Set();
  const UNASSIGNED = "user:unassigned";

  const category = (g) =>
    g.isUnassigned ? "unassigned" : g.isContext ? "context" : g.identityStatus;
  const statusText = (g) =>
    g.isUnassigned
      ? "待归组"
      : g.isContext
        ? "环境 / 同框资料"
        : data.vocabulary.certainty[g.identityStatus] || "具体身份未定";
  const scopeText = (scope) =>
    scope ? data.vocabulary.scopes[scope] || scope : "";
  const roleOf = (g, index) => (g.photoRoles || {})[String(index)] || {};
  const roleText = (g, index) => {
    const role = roleOf(g, index);
    return [scopeText(role.scope), ...(role.parts || [])]
      .filter(Boolean)
      .join(" · ");
  };
  const megabytes = (bytes) => (bytes / 1e6).toFixed(2) + " MB";
  const day = (p) => (p?.time || "").slice(0, 10);

  function ul(items, cls) {
    const list = elem("ul", cls);
    for (const item of items || []) if (item) list.append(elem("li", "", item));
    return list;
  }
  function facts(values) {
    const list = elem("dl", "facts");
    for (const [key, value] of Object.entries(values || {}))
      list.append(elem("dt", "", key), elem("dd", "", value));
    return list;
  }
  function badge(g) {
    return elem("span", "badge " + category(g), statusText(g));
  }
  function sourceLink(source) {
    const text = source.title || source.url || "资料来源";
    try {
      const url = new URL(source.url);
      if (
        !["http:", "https:"].includes(url.protocol) ||
        url.username ||
        url.password
      )
        return elem("span", "source", text);
      const link = elem("a", "source", text);
      link.href = url.href;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      return link;
    } catch {
      return elem("span", "source", text);
    }
  }
  function say(text, error = false) {
    $("notice").textContent = text;
    $("notice").classList.toggle("error", error);
  }
  async function request(url, body) {
    const response = await fetch(
      url,
      body
        ? {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(body),
          }
        : {},
    );
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || "REQUEST_FAILED");
    return result;
  }
  function explain(error) {
    const code = error.message || "";
    if (/REVISION|SOURCE_EVIDENCE_CHANGED/.test(code))
      return "另一个窗口刚保存过修改，或整理记录有更新。画面已重新载入，请再操作一次。";
    if (/RELATION_EXISTS/.test(code)) return "这两个物件之间已经有这条关系。";
    if (/READ_ONLY/.test(code)) return "当前是只读预览，修改不会保存。";
    if (/NOTHING_TO_UNDO/.test(code)) return "没有可以撤销的修改。";
    if (/NO_CHANGE/.test(code)) return "内容和原来一样，没有需要保存的修改。";
    return "这次修改没有保存，请重试。（" + code + "）";
  }

  function adopt(result) {
    // Every write answers with the full current groups, so the page never guesses the saved state.
    data.groups = result.groups;
    data.grouping = {
      ...data.grouping,
      revision: result.revision,
      baseFingerprint: result.baseFingerprint,
      canUndo: result.canUndo,
    };
    if (result.history) data.history = result.history.slice(-30);
    index();
  }
  function index() {
    photos = new Map(data.photos.map((p) => [p.index, p]));
    groups = new Map(data.groups.map((g) => [g.key, g]));
    for (const p of data.photos) p.groups = [];
    for (const g of data.groups)
      for (const i of g.indices) photos.get(i)?.groups.push(g.key);
    haystacks = new Map(
      data.groups.map((g) => [
        g.key,
        [
          g.title,
          g.kind,
          ...Object.values(g.known || {}),
          ...g.indices.map((i) => {
            const p = photos.get(i);
            return `#${i} ${p?.name} ${p?.time} ${p?.visibleText}`;
          }),
        ]
          .join(" ")
          .toLowerCase(),
      ]),
    );
  }

  async function mutate(operations, done) {
    if (busy || data.readOnly) {
      if (data.readOnly) say("当前是只读预览，修改不会保存。", true);
      return false;
    }
    busy = true;
    try {
      const result = await request("/api/grouping/commit", {
        expectedRevision: data.grouping.revision,
        baseFingerprint: data.grouping.baseFingerprint,
        requestId: newId(),
        operations,
      });
      adopt(result);
      say(done + " 可点右上角“撤销上一次修改”。");
      return true;
    } catch (error) {
      say(explain(error), !/NO_CHANGE/.test(error.message));
      if (/REVISION|SOURCE_EVIDENCE_CHANGED/.test(error.message))
        await reload();
      return false;
    } finally {
      busy = false;
      refresh();
    }
  }
  async function undo() {
    if (busy || !data.grouping.canUndo) return;
    busy = true;
    try {
      const result = await request("/api/grouping/undo", {
        expectedRevision: data.grouping.revision,
        baseFingerprint: data.grouping.baseFingerprint,
        requestId: newId(),
      });
      adopt(result);
      say("已撤销上一次修改。");
    } catch (error) {
      say(explain(error), true);
    } finally {
      busy = false;
      refresh();
    }
  }
  function refresh() {
    banner();
    renderList();
    if (selected && groups.has(selected.key)) {
      selected = groups.get(selected.key);
      renderGroup(currentIndex);
    } else if (selected) {
      selected = null;
      $("viewer").hidden = true;
      $("welcome").hidden = false;
    }
  }
  async function reload() {
    try {
      data = await request("/api/data");
      index();
      document.title = data.batch.title + " · 核对工作台";
      $("batch-title").textContent = data.batch.title;
      $("role-filter").replaceChildren(
        option("all", "全部照片"),
        ...Object.entries(data.vocabulary.scopes).map(([key, text]) =>
          option(key, text),
        ),
        option("none", "未指定范围"),
      );
      refresh();
    } catch (error) {
      say("暂时未能读取整理记录：" + error.message, true);
    }
  }

  function banner() {
    const real = data.groups.filter((g) => !g.isUnassigned);
    const reviewed = real.filter((g) => g.reviewed).length;
    const tray = groups.get(UNASSIGNED);
    $("progress").textContent =
      `已核对 ${reviewed} / ${real.length} 组 · ${data.photos.length} 张照片` +
      (tray ? ` · 待归组 ${tray.indices.length} 张` : "");
    $("undo-last").disabled = !data.grouping.canUndo || data.readOnly;
    const last = [...(data.history || [])].reverse().find((h) => !h.undoneAt);
    $("undo-last").title = last
      ? "上一次：" + last.summary.map((s) => s.targetTitle || s.type).join("、")
      : "";
    const summary = $("welcome-counts");
    summary.replaceChildren();
    for (const key of [
      "confirmed",
      "probable",
      "partial",
      "unknown",
      "context",
    ]) {
      const list = real.filter((g) => category(g) === key);
      const text =
        key === "context" ? "环境 / 同框资料" : data.vocabulary.certainty[key];
      const button = elem(
        "button",
        "welcome-count " + key,
        `${text} · ${list.length} 组`,
      );
      button.onclick = () => {
        $("certainty-filter").value = key;
        renderList();
      };
      summary.append(button);
    }
    if (data.readOnly) say("当前是只读预览：可以查看和预览调整，不会保存。");
    else if (data.grouping.baseChangedSinceSave)
      say("整理记录在你上次保存之后有更新；你的修改都保留着。");
  }

  function matchesReview(g, value) {
    if (value === "todo") return !g.reviewed && !g.isUnassigned;
    if (value === "done") return g.reviewed;
    if (value === "adjusted") return g.ownerAdjusted;
    if (value === "noted") return (g.notes || []).length > 0;
    return true;
  }
  function renderList() {
    if (!data) return;
    const dateValue = $("date-filter").value;
    const dates = [...new Set(data.photos.map(day).filter(Boolean))].sort();
    $("date-filter").replaceChildren(
      option("all", "全部日期"),
      ...dates.map((d) => option(d, d)),
    );
    $("date-filter").value = dates.includes(dateValue) ? dateValue : "all";
    const tokens = $("search")
      .value.trim()
      .toLowerCase()
      .split(/\s+/)
      .filter(Boolean);
    const wanted = $("certainty-filter").value;
    const review = $("review-filter").value;
    const first = (g) =>
      g.indices.map((i) => photos.get(i)?.time || "9999").sort()[0] || "9999";
    const list = data.groups.filter(
      (g) =>
        (wanted === "all" || category(g) === wanted) &&
        matchesReview(g, review) &&
        ($("date-filter").value === "all" ||
          g.indices.some(
            (i) => day(photos.get(i)) === $("date-filter").value,
          )) &&
        tokens.every((token) => haystacks.get(g.key).includes(token)),
    );
    const order = $("sort-filter").value;
    if (order === "date") {
      const key = new Map(list.map((g) => [g.key, first(g)]));
      list.sort((a, b) => key.get(a.key).localeCompare(key.get(b.key)));
    } else if (order === "count")
      list.sort((a, b) => b.indices.length - a.indices.length);
    else list.sort((a, b) => a.title.localeCompare(b.title, "zh"));
    // The tray of photos waiting for a group always comes first.
    list.sort(
      (a, b) =>
        Number(Boolean(b.isUnassigned)) - Number(Boolean(a.isUnassigned)),
    );
    $("library-count").textContent = `${list.length} 个物件和资料组`;

    const visible = new Set(list.map((g) => g.key));
    const flat = tokens.length > 0 || wanted !== "all" || review !== "all";
    const ordered = [];
    const walk = (g, depth) => {
      ordered.push([g, depth]);
      if (expanded.has(g.key) || flat)
        for (const child of list.filter((x) => x.parent === g.key))
          walk(child, depth + 1);
    };
    for (const g of list) if (!g.parent || !visible.has(g.parent)) walk(g, 0);

    const area = $("items");
    area.replaceChildren();
    for (const [g, depth] of ordered) {
      const row = elem(
        "button",
        "item" +
          (selected?.key === g.key ? " active" : "") +
          (depth ? " child" : "") +
          (g.isContext ? " site" : "") +
          (g.reviewed ? " reviewed" : ""),
      );
      const cover = g.representatives[0] || g.indices[0];
      const image = cover ? thumb(cover, g.title) : elem("img");
      const text = elem("div");
      text.append(
        badge(g),
        elem("strong", "", g.title),
        elem(
          "small",
          "",
          `${g.indices.length} 张 · ${g.kind || "物件"}` +
            (g.reviewed ? " · ✓ 已核对" : "") +
            (g.ownerAdjusted ? " · 已改" : ""),
        ),
        elem("small", "", day(photos.get(cover)) || "拍摄时间未记录"),
      );
      if (!g.reviewed && g.unknown?.length && category(g) !== "confirmed")
        text.append(elem("small", "question", "待看：" + g.unknown[0]));
      row.append(image, text);
      row.onclick = () => select(g);
      const children = list.filter((x) => x.parent === g.key).length;
      if (children && !flat) {
        const wrap = elem("div", "tree-row");
        const toggle = elem(
          "button",
          "tree-toggle",
          (expanded.has(g.key) ? "▾" : "▸") + " " + children,
        );
        toggle.setAttribute("aria-label", "展开或收起" + g.title + "的子物件");
        toggle.onclick = () => {
          if (expanded.has(g.key)) expanded.delete(g.key);
          else expanded.add(g.key);
          renderList();
        };
        wrap.append(toggle, row);
        area.append(wrap);
      } else area.append(row);
    }
  }

  function select(g, index) {
    selected = g;
    $("welcome").hidden = true;
    $("viewer").hidden = false;
    $("role-filter").value = "all";
    renderList();
    renderGroup(index);
  }
  function renderGroup(index) {
    const g = selected;
    $("object-title").textContent = g.title;
    $("identity-status").replaceChildren(
      badge(g),
      elem("span", "", g.identityReason || ""),
    );
    $("kind").textContent = g.kind || "物件";
    $("object-summary").textContent =
      (g.isContext ? "这是场所或环境资料，其中的物件各自成组。 " : "") +
      `${g.indices.length} 张照片。` +
      (g.reviewFactsNeedRecheck
        ? "你调整过这一组的照片，名称和资料请对照现在的照片再看一遍。"
        : "");
    const toggle = $("mark-reviewed");
    toggle.hidden = Boolean(g.isUnassigned);
    toggle.textContent = g.reviewed
      ? "✓ 已核对（点此取消）"
      : "这一组没问题，标为已核对";
    toggle.classList.toggle("done", Boolean(g.reviewed));
    toggle.disabled = data.readOnly;
    const scope = $("role-filter").value;
    filtered = g.indices.filter((i) => {
      const own = roleOf(g, i).scope;
      return scope === "all" || (scope === "none" ? !own : own === scope);
    });
    if (!filtered.length) {
      $("role-filter").value = "all";
      filtered = g.indices.slice();
    }
    const wanted = index || g.representatives[0] || filtered[0];
    showPhoto(filtered.includes(wanted) ? wanted : filtered[0]);
  }
  function showPhoto(i) {
    currentIndex = i;
    scale = 1;
    const p = photos.get(i);
    const image = $("main-image");
    image.className = "fit";
    image.style.width = "";
    if (!p) {
      image.removeAttribute("src");
      $("file-name").textContent = "这一组现在没有照片";
      $("file-meta").textContent = "";
      $("filmstrip").replaceChildren();
      $("evidence").replaceChildren();
      return;
    }
    image.fetchPriority = "high";
    image.src = "/photo/" + i;
    image.alt = p.name;
    $("file-name").textContent = `#${i} · ${p.name}`;
    $("file-meta").textContent =
      (p.width ? `原始文件 ${p.width}×${p.height} · ` : "") +
      megabytes(p.bytes) +
      (p.candidate ? ` · 压缩后 ${megabytes(p.candidate.bytes)}` : "") +
      (p.rotation ? ` · 已顺时针转 ${p.rotation}°` : "");
    $("photo-position").textContent =
      `${filtered.indexOf(i) + 1} / ${filtered.length}`;
    $("strip-count").textContent =
      `当前 ${filtered.length} 张 / 本组 ${selected.indices.length} 张`;
    const strip = $("filmstrip");
    strip.replaceChildren();
    for (const n of filtered) {
      const x = photos.get(n);
      const button = elem("button", "thumb" + (n === i ? " active" : ""));
      const small = thumb(n, x.name);
      button.append(
        small,
        elem("small", "", `#${n} ${roleText(selected, n) || "未指定"}`),
        elem("small", "", x.name),
      );
      button.onclick = () => showPhoto(n);
      strip.append(button);
    }
    strip
      .querySelector(".active")
      ?.scrollIntoView({ block: "nearest", inline: "nearest" });
    renderEvidence();
  }

  // 拍摄范围 and 物件部位 of one or more photos of the selected group.
  function roleEditor(indices, onDone) {
    const g = selected;
    const box = elem("div", "role-editor");
    const one = indices.length === 1 ? roleOf(g, indices[0]) : {};
    const scope = elem("select");
    scope.setAttribute("aria-label", "拍摄范围");
    scope.append(option("", "未指定"));
    for (const [key, text] of Object.entries(data.vocabulary.scopes))
      scope.append(option(key, text));
    scope.value = one.scope || "";
    const parts = elem("input");
    parts.setAttribute("aria-label", "物件部位");
    parts.placeholder = "如：碑阳、碑额、题跋（用顿号或逗号分开）";
    parts.value = (one.parts || []).join("、");
    const known = elem("datalist");
    known.id = "known-parts";
    const used = new Set(
      data.groups.flatMap((x) =>
        Object.values(x.photoRoles || {}).flatMap((r) => r.parts || []),
      ),
    );
    for (const text of [
      "碑阳",
      "碑阴",
      "碑侧",
      "碑额",
      "碑座",
      "志盖",
      "志石",
      "卷首",
      "本幅",
      "题跋",
      "印章",
      "款识",
      ...used,
    ])
      known.append(option(text, text));
    parts.setAttribute("list", "known-parts");
    const save = elem(
      "button",
      "primary",
      indices.length === 1
        ? "保存这张的标注"
        : `标注选中的 ${indices.length} 张`,
    );
    save.disabled = data.readOnly || !indices.length;
    save.onclick = async () => {
      const tags = [
        ...new Set(
          parts.value
            .split(/[、,，;；\n]/)
            .map((t) => t.trim())
            .filter(Boolean),
        ),
      ];
      const operation = {
        type: "role",
        groupKey: g.key,
        photoIndices: indices,
        scope: scope.value || null,
      };
      // With several photos chosen, an empty 部位 box keeps each photo's own tags.
      if (indices.length === 1 || tags.length) operation.parts = tags;
      if (await mutate([operation], `已标注 ${indices.length} 张照片。`))
        onDone?.();
    };
    const first = elem("label", "", "拍摄范围");
    first.append(scope);
    const second = elem("label", "", "物件部位（可不填）");
    second.append(parts, known);
    box.append(first, second, save);
    return box;
  }

  function relationRows(g) {
    const rows = [];
    for (const link of g.related || [])
      if (link && typeof link === "object" && link.type)
        rows.push({
          from: g.key,
          to: link.objectKey,
          type: link.type,
          note: link.note || "",
          other: link.objectKey,
          text: data.vocabulary.relations[link.type]?.label || link.type,
        });
    for (const x of data.groups)
      for (const link of x.related || [])
        if (
          link &&
          typeof link === "object" &&
          link.type &&
          link.objectKey === g.key
        )
          rows.push({
            from: x.key,
            to: g.key,
            type: link.type,
            note: link.note || "",
            other: x.key,
            text: data.vocabulary.relations[link.type]?.reverse || link.type,
          });
    return rows;
  }
  function relationSection(g) {
    const box = elem("div", "relations");
    box.append(elem("h2", "", "与其他物件的关系"));
    const rows = relationRows(g);
    if (!rows.length)
      box.append(elem("p", "controls-note", "还没有记录关系。"));
    for (const row of rows) {
      const other = groups.get(row.other);
      const line = elem("div", "relation-row");
      const open = elem(
        "button",
        "child-link",
        `${row.text}：${other?.title || row.other}`,
      );
      open.onclick = () => {
        if ($("details").open) $("details").close();
        if (other) select(other);
      };
      const remove = elem("button", "relation-remove", "删除");
      remove.disabled = data.readOnly;
      remove.setAttribute("aria-label", "删除这条关系");
      remove.onclick = () =>
        mutate(
          [
            {
              type: "unrelate",
              fromKey: row.from,
              toKey: row.to,
              relationType: row.type,
            },
          ],
          "已删除这条关系。",
        );
      line.append(open, remove);
      box.append(line);
      if (row.note) box.append(elem("p", "controls-note", row.note));
    }
    if (g.isUnassigned) return box;
    const form = elem("details", "relation-form");
    form.append(elem("summary", "", "添加一条关系"));
    const kind = elem("select");
    kind.setAttribute("aria-label", "关系类型");
    for (const [key, value] of Object.entries(data.vocabulary.relations))
      kind.append(option(key, "这一件" + value.label.replace("…", "另一件")));
    const find = elem("input");
    find.type = "search";
    find.placeholder = "搜索另一件的名称或文件名";
    const target = elem("select");
    target.setAttribute("aria-label", "另一件物件");
    const fill = () => {
      const tokens = find.value
        .trim()
        .toLowerCase()
        .split(/\s+/)
        .filter(Boolean);
      target.replaceChildren(option("", "请选择另一件物件"));
      let shown = 0;
      for (const x of data.groups) {
        if (x.key === g.key || x.isUnassigned) continue;
        if (!tokens.every((t) => haystacks.get(x.key).includes(t))) continue;
        target.append(option(x.key, `${x.title}（${x.indices.length} 张）`));
        if (++shown >= 60) break;
      }
    };
    find.oninput = fill;
    fill();
    const note = elem("input");
    note.placeholder = "补充说明（可不填）";
    note.maxLength = 500;
    const add = elem("button", "primary", "添加关系");
    add.disabled = data.readOnly;
    add.onclick = () => {
      if (!target.value) {
        target.focus();
        return;
      }
      mutate(
        [
          {
            type: "relate",
            fromKey: g.key,
            toKey: target.value,
            relationType: kind.value,
            note: note.value,
          },
        ],
        "已添加关系。",
      );
    };
    form.append(kind, find, target, note, add);
    box.append(form);
    return box;
  }
  function noteSection(g, photoIndex) {
    const box = elem("div", "notes");
    box.append(elem("h2", "", "给整理者的留言"));
    for (const item of g.notes || []) {
      const line = elem("div", "saved");
      line.append(
        elem(
          "span",
          "",
          (item.photoIndex ? `#${item.photoIndex}：` : "整组：") + item.text,
        ),
      );
      const remove = elem("button", "relation-remove", "删除");
      remove.disabled = data.readOnly;
      remove.onclick = () =>
        mutate(
          [{ type: "unnote", groupKey: g.key, noteId: item.id }],
          "已删除留言。",
        );
      line.append(remove);
      box.append(line);
    }
    const text = elem("textarea");
    text.rows = 3;
    text.maxLength = 2000;
    text.placeholder =
      "例如：名称应为某某碑；这张是另一通碑的背面；作者写错了。下一轮整理会按留言更正。";
    const about = elem("select");
    about.setAttribute("aria-label", "留言针对");
    about.append(option("group", "针对整组"));
    if (photoIndex) about.append(option("photo", `针对 #${photoIndex} 这张`));
    const save = elem("button", "primary", "保存留言");
    save.disabled = data.readOnly;
    save.onclick = () => {
      if (!text.value.trim()) {
        text.focus();
        return;
      }
      mutate(
        [
          {
            type: "note",
            groupKey: g.key,
            noteId: newId(),
            photoIndex: about.value === "photo" ? photoIndex : null,
            text: text.value,
          },
        ],
        "留言已保存。",
      );
    };
    box.append(text, about, save);
    return box;
  }

  function objectEvidence(g) {
    const box = elem("div");
    const jump = (target, text) => {
      const link = elem("button", "child-link", text);
      link.onclick = () => {
        if ($("details").open) $("details").close();
        select(target);
      };
      return link;
    };
    if (g.parent && groups.has(g.parent))
      box.append(
        jump(
          groups.get(g.parent),
          "所属场所 / 整体：" + groups.get(g.parent).title,
        ),
      );
    const children = data.groups.filter((x) => x.parent === g.key);
    if (children.length) {
      box.append(elem("h2", "", "其中的物件 / 组成部分"));
      for (const child of children)
        box.append(jump(child, `${child.title} · ${child.indices.length} 张`));
    }
    box.append(relationSection(g));
    if (g.reviewFactsNeedRecheck)
      box.append(
        elem(
          "p",
          "uncertain",
          "你调整过这一组的照片。下面是原来的名称、作者和年代资料，请对照现在的照片核对。",
        ),
      );
    if (Object.keys(g.links || {}).length)
      box.append(elem("h2", "", "对应的时间轴 / Catalog 条目"), facts(g.links));
    if (Object.keys(g.known || {}).length)
      box.append(elem("h2", "", "已有直接依据的信息"), facts(g.known));
    if (Object.keys(g.inferred || {}).length)
      box.append(
        elem("h2", "", "推断与候选（尚未确定）"),
        Object.assign(facts(g.inferred), { className: "facts uncertain" }),
      );
    if (g.evidence?.length)
      box.append(elem("h2", "", "为何归在同一物件下"), ul(g.evidence));
    if (g.unknown?.length)
      box.append(elem("h2", "", "仍未核定"), ul(g.unknown, "uncertain"));
    if (g.sources?.length) {
      box.append(elem("h2", "", "资料来源"));
      for (const source of g.sources) box.append(sourceLink(source));
    }
    const before = (g.priorGroupingEvidence || []).filter(
      (x) => x.key !== g.key,
    );
    if (before.length) {
      box.append(elem("h2", "", "调整前各组的资料"));
      for (const item of before) {
        box.append(elem("h3", "", item.title));
        if (Object.keys(item.known || {}).length) box.append(facts(item.known));
      }
    }
    box.append(noteSection(g, currentIndex));
    return box;
  }
  function renderEvidence() {
    const p = photos.get(currentIndex);
    const box = $("evidence");
    box.replaceChildren();
    $("image-info-tab").classList.toggle("active", info === "image");
    $("object-info-tab").classList.toggle("active", info === "object");
    if (info === "object") {
      box.append(objectEvidence(selected));
      return;
    }
    box.append(elem("h2", "", "这张照片的标注"), roleEditor([currentIndex]));
    if (p.upload === "skip" || p.duplicateOf)
      box.append(
        elem(
          "p",
          "photo-proposal",
          (p.uploadNote || "拟不上传") +
            (p.duplicateOf ? ` · 与 #${p.duplicateOf} 相同` : ""),
        ),
      );
    if (p.observation)
      box.append(
        elem("h2", "", "这张照片里能看到什么"),
        elem("p", "observation", p.observation),
      );
    if (p.visibleText)
      box.append(
        elem("h3", "", "读到的文字"),
        elem("div", "read-text", p.visibleText),
      );
    if (p.basis.length)
      box.append(elem("h3", "", "对应依据"), ul(p.basis, "basis"));
    if (p.open.length)
      box.append(elem("h3", "", "这张还不确定的"), ul(p.open, "uncertain"));
    const others = p.groups
      .filter((key) => key !== selected.key)
      .map((key) => groups.get(key))
      .filter(Boolean);
    if (others.length) {
      box.append(elem("h2", "", "这张照片还出现在"));
      for (const g of others) {
        const link = elem("button", "child-link", g.title);
        link.onclick = () => select(g, currentIndex);
        box.append(link);
      }
    }
    box.append(
      elem("h2", "", "拍摄记录"),
      facts({
        文件: p.name,
        拍摄时间: p.time || "未记录",
        相机: p.camera || "未记录",
        镜头: p.lens || "未记录",
        像素: p.width ? `${p.width} × ${p.height}` : "未记录",
        文件指纹: p.hash.slice(0, 16) + "…",
      }),
    );
    if (p.livePair.length)
      box.append(
        elem(
          "p",
          "controls-note",
          "动态照片配对：" + p.livePair.map((n) => "#" + n).join("、"),
        ),
      );
    box.append(noteSection(selected, currentIndex));
  }

  function gallery() {
    const g = selected;
    const body = $("details-body");
    const chosen = new Set();
    const draw = () => {
      body.replaceChildren(
        elem("h1", "", `${g.title} · 全部 ${g.indices.length} 张`),
        elem(
          "p",
          "controls-note",
          "点照片下方的方框可多选，然后一次标注拍摄范围和物件部位；点图片本身回到该张。",
        ),
      );
      const tools = elem("div", "gallery-tools");
      const all = elem(
        "button",
        "",
        chosen.size === g.indices.length ? "取消全选" : "全选",
      );
      all.onclick = () => {
        if (chosen.size === g.indices.length) chosen.clear();
        else for (const i of g.indices) chosen.add(i);
        draw();
      };
      const blank = elem("button", "", "选中未指定范围的");
      blank.onclick = () => {
        chosen.clear();
        for (const i of g.indices) if (!roleOf(g, i).scope) chosen.add(i);
        draw();
      };
      tools.append(all, blank, elem("strong", "", `已选 ${chosen.size} 张`));
      body.append(tools);
      if (chosen.size)
        body.append(
          roleEditor([...chosen], () => {
            chosen.clear();
            draw();
          }),
        );
      const grid = elem("div", "gallery-grid");
      for (const i of g.indices) {
        const p = photos.get(i);
        const cell = elem(
          "div",
          "gallery-photo" + (chosen.has(i) ? " chosen" : ""),
        );
        const open = elem("button", "gallery-open");
        open.append(thumb(i, p.name));
        open.onclick = () => {
          $("details").close();
          $("role-filter").value = "all";
          filtered = g.indices.slice();
          showPhoto(i);
        };
        const pick = elem("label", "gallery-pick");
        const check = elem("input");
        check.type = "checkbox";
        check.checked = chosen.has(i);
        check.onchange = () => {
          if (check.checked) chosen.add(i);
          else chosen.delete(i);
          draw();
        };
        pick.append(
          check,
          elem("span", "", `#${i} · ${roleText(g, i) || "未指定"}`),
        );
        cell.append(open, pick, elem("small", "", p.name));
        grid.append(cell);
      }
      body.append(grid);
    };
    draw();
    $("details").showModal();
  }
  function enlarge() {
    const p = photos.get(currentIndex);
    if (!p) return;
    const body = $("details-body");
    body.replaceChildren(elem("h1", "", `#${p.index} · ${p.name}`));
    const image = elem("img", "enlarged");
    image.src = "/photo/" + p.index;
    image.alt = p.name;
    const state = elem("span", "controls-note", "当前：审核图");
    const show = (path, text) => {
      state.textContent = "正在载入…";
      image.onload = () => (state.textContent = "当前：" + text);
      image.onerror = () => (state.textContent = "读取失败，原图未改动");
      image.src = path + p.index;
    };
    const full = elem("button", "", "原像素细读");
    full.onclick = () => show("/full/", "原像素");
    const review = elem("button", "", "审核图");
    review.onclick = () => show("/photo/", "审核图");
    const actual = elem("button", "", "按原像素放大 / 适应宽度");
    actual.onclick = () => image.classList.toggle("native-size");
    body.append(review, full);
    if (p.candidate) {
      const compressed = elem(
        "button",
        "",
        `压缩后（${megabytes(p.candidate.bytes)}）`,
      );
      compressed.onclick = () => show("/candidate/", "压缩后");
      body.append(compressed);
    }
    body.append(actual, state, image);
    $("details").showModal();
  }
  function compare() {
    const p = photos.get(currentIndex);
    if (!p) return;
    const body = $("details-body");
    body.replaceChildren(
      elem("h1", "", "并排对照"),
      elem(
        "p",
        "controls-note",
        "用来判断两张是不是同一件：看文字、裂纹、纸边、印章和现场。",
      ),
    );
    const find = elem("input");
    find.type = "search";
    find.placeholder = "搜索另一张：文件名、编号或作品名（不填则列出本组照片）";
    const pick = elem("select");
    pick.setAttribute("aria-label", "选择对照照片");
    const grid = elem("div", "compare-grid");
    const left = elem("div");
    const right = elem("div");
    const mine = elem("img");
    mine.src = "/photo/" + currentIndex;
    mine.alt = p.name;
    left.append(
      mine,
      elem("p", "", `#${currentIndex} ${p.name}`),
      elem("small", "", p.time || ""),
    );
    const update = () => {
      right.replaceChildren();
      const other = photos.get(Number(pick.value));
      if (!other) return;
      const image = elem("img");
      image.src = "/photo/" + other.index;
      image.alt = other.name;
      right.append(
        image,
        elem("p", "", `#${other.index} ${other.name}`),
        elem(
          "small",
          "",
          other.groups.map((key) => groups.get(key)?.title).join("、"),
        ),
      );
    };
    const fill = () => {
      const tokens = find.value
        .trim()
        .toLowerCase()
        .split(/\s+/)
        .filter(Boolean);
      const ids = tokens.length
        ? data.photos
            .filter((x) => {
              const hay =
                `#${x.index} ${x.name} ${x.groups.map((key) => groups.get(key)?.title).join(" ")}`.toLowerCase();
              return (
                x.index !== currentIndex && tokens.every((t) => hay.includes(t))
              );
            })
            .slice(0, 100)
            .map((x) => x.index)
        : selected.indices.filter((n) => n !== currentIndex);
      pick.replaceChildren(
        ...ids.map((n) => option(n, `#${n} ${photos.get(n).name}`)),
      );
      update();
    };
    find.oninput = fill;
    pick.onchange = update;
    grid.append(left, right);
    body.append(find, pick, grid);
    fill();
    $("details").showModal();
  }

  function zoom(step) {
    scale = Math.max(0.5, Math.min(6, scale + step));
    const image = $("main-image");
    image.className = "";
    image.style.width = 100 * scale + "%";
  }
  function step(offset) {
    if (!filtered.length) return;
    showPhoto(
      filtered[
        (filtered.indexOf(currentIndex) + offset + filtered.length) %
          filtered.length
      ],
    );
  }
  function launchGrouping(single) {
    window.openArtVennGrouping(selected?.key, single ? currentIndex : null);
  }

  $("organize-all").onclick = () => launchGrouping(false);
  $("organize-current").onclick = () => launchGrouping(false);
  $("organize-photo").onclick = () => launchGrouping(true);
  $("undo-last").onclick = undo;
  $("refresh").onclick = reload;
  $("mark-reviewed").onclick = () =>
    mutate(
      [
        {
          type: "review",
          groupKey: selected.key,
          reviewed: !selected.reviewed,
        },
      ],
      selected.reviewed ? "已取消“已核对”。" : "已标为已核对。",
    );
  $("group-info").onclick = () => {
    $("details-body").replaceChildren(
      elem("h1", "", selected.title),
      objectEvidence(selected),
    );
    $("details").showModal();
  };
  $("close-details").onclick = () => $("details").close();
  for (const id of [
    "certainty-filter",
    "review-filter",
    "date-filter",
    "sort-filter",
  ])
    $(id).onchange = renderList;
  $("search").oninput = renderList;
  $("role-filter").onchange = () => renderGroup(currentIndex);
  $("prev").onclick = () => step(-1);
  $("next").onclick = () => step(1);
  $("zoom-in").onclick = () => zoom(0.5);
  $("zoom-out").onclick = () => zoom(-0.5);
  $("zoom-reset").onclick = () => {
    scale = 1;
    $("main-image").className = "fit";
    $("main-image").style.width = "";
  };
  $("compare").onclick = compare;
  $("gallery").onclick = gallery;
  $("enlarge").onclick = enlarge;
  $("image-info-tab").onclick = () => {
    info = "image";
    renderEvidence();
  };
  $("object-info-tab").onclick = () => {
    info = "object";
    renderEvidence();
  };
  document.addEventListener("keydown", (event) => {
    if (!selected || document.querySelector("dialog[open]")) return;
    if (/^(INPUT|TEXTAREA|SELECT)$/.test(event.target.tagName)) return;
    if (event.key === "ArrowLeft") step(-1);
    else if (event.key === "ArrowRight") step(1);
  });
  window.addEventListener("artvenn-grouping-saved", async (event) => {
    const previous = selected?.key;
    await reload();
    const key = event.detail.focusKey || previous;
    if (key && groups.has(key)) select(groups.get(key));
  });
  reload();
})();
