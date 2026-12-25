/* global document, window, fetch, crypto, requestAnimationFrame, CSS, structuredClone, CustomEvent, URLSearchParams, location */
"use strict";
(() => {
  const make = (tag, cls, text) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text !== undefined) node.textContent = String(text);
    return node;
  };
  const button = (label, fn, cls = "") => {
    const node = make("button", cls, label);
    node.type = "button";
    node.disabled = busy;
    node.onclick = (event) => {
      if (!busy) return fn(event);
    };
    return node;
  };
  const unique = (values) => [...new Set(values)];
  const id = () => crypto.randomUUID();
  let ui,
    chooser,
    data,
    photoMap,
    baseGroups,
    currentGroups,
    workKeys = [],
    selectedPhotos = new Map(),
    selectedGroups = new Set(),
    operations = [],
    preview = null,
    revision = 0,
    baseFingerprint = "",
    requestId = "",
    busy = false,
    canUndo = false,
    expanded = new Set(),
    query = "",
    date = "",
    searchLimit = 30;
  const byKey = () => new Map(currentGroups.map((g) => [g.key, g]));
  const associationCount = () =>
    [...selectedPhotos.values()].reduce((n, ids) => n + ids.size, 0);
  const photoCount = () =>
    new Set([...selectedPhotos.values()].flatMap((ids) => [...ids])).size;
  const photoSelections = () =>
    [...selectedPhotos]
      .filter(([, ids]) => ids.size)
      .map(([groupKey, ids]) => ({ groupKey, photoIndices: [...ids] }));
  const hasChanges = () => operations.length > 0;
  const findGroup = (key) => currentGroups.find((g) => g.key === key);
  const payload = (ops) => ({
    expectedRevision: revision,
    baseFingerprint,
    requestId,
    operations: ops,
  });
  const field = (label, input) => {
    const node = make("label");
    node.append(make("span", "", label), input);
    return node;
  };
  const img = (index) => window.artvennThumb(index, photoMap.get(index)?.name);
  const scopeOf = (g, index) => {
    const role = (g.photoRoles || {})[String(index)] || {};
    return [data.vocabulary.scopes[role.scope], ...(role.parts || [])]
      .filter(Boolean)
      .join(" · ");
  };
  function brief(g, count = 4) {
    const row = make("div", "arr-mini-strip");
    for (const i of (g.representatives?.length
      ? unique([...g.representatives, ...g.indices])
      : g.indices
    ).slice(0, count))
      row.append(img(i));
    return row;
  }
  function say(message, error = false) {
    ui.message.textContent = message;
    ui.message.classList.toggle("error", error);
  }
  function errorMessage(error) {
    const code = error.message || "";
    if (
      /REVISION|SOURCE_EVIDENCE_CHANGED|BASE.*CHANGED|STALE|FINGERPRINT/.test(
        code,
      )
    ) {
      ui.rebase.hidden = false;
      return "其他窗口或核对记录已有更新。这次未保存的调整仍在，请先保留当前画面，点击“按最新分组重新校验”可保留这些操作重新比对。";
    }
    if (/CYCLE|PARENT/.test(code))
      return "这次合并涉及整体与其组件，请先把要移动的照片单独选出，再调整归属。";
    if (/EMPTY|NO.*SELECTION|AT_LEAST|NOTHING/.test(code))
      return "请先选择要调整的照片或至少两个组。";
    if (/TITLE|NAME/.test(code)) return "请给新组填写一个简短名称。";
    return "这次调整没有保存，当前选择和操作仍保留。请检查所选图片与目标组后重试。";
  }
  async function api(path, body) {
    const response = await fetch(
      path,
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
  function build() {
    if (ui) return;
    const dialog = make("dialog", "arr-editor");
    dialog.id = "grouping-editor";
    dialog.setAttribute("aria-label", "直观调整图片分组");
    const header = make("header", "arr-header");
    const heading = make("div");
    heading.append(
      make("h1", "", "调整照片分组"),
      make("p", "", "选中照片移到另一组，也可直接拖动；勾选多个组后合并。"),
    );
    const close = button("返回审核", closeEditor, "arr-close");
    header.append(heading, close);
    const message = make("div", "arr-message");
    message.setAttribute("role", "status");
    const layout = make("div", "arr-layout");
    const sidebar = make("aside", "arr-browser");
    const browserHead = make("div", "arr-browser-head");
    browserHead.append(make("h2", "", "找组 / 找照片"));
    const search = make("input");
    search.type = "search";
    search.placeholder = "作品名、文件名、照片编号";
    search.setAttribute("aria-label", "搜索待调整的组");
    search.oninput = () => {
      query = search.value;
      searchLimit = 30;
      renderBrowser();
    };
    const datePicker = make("select");
    datePicker.setAttribute("aria-label", "按拍摄日期找组");
    datePicker.onchange = () => {
      date = datePicker.value;
      searchLimit = 30;
      renderBrowser();
    };
    const queue = button("查看待归组照片", () => {
      const g = findGroup("user:unassigned");
      if (g) {
        addGroup(g.key);
        say("把待归组里的照片选中，再移到正确的组。");
      } else say("目前没有暂存待归组的照片。");
    });
    browserHead.append(search, datePicker, queue);
    const results = make("div", "arr-results");
    sidebar.append(browserHead, results);
    const main = make("section", "arr-main");
    const toolbar = make("div", "arr-toolbar");
    const selection = make("strong", "arr-selection");
    const move = button("移动选中照片…", () => chooseDestination());
    const split = button("选中照片另成一组", () => chooseNewGroup());
    const unassign = button("先放入待归组", () =>
      stage({ type: "unassign", selections: photoSelections() }),
    );
    const clear = button("清空选图", () => {
      selectedPhotos.clear();
      renderBoard();
    });
    const merge = button("合并选中的组…", () => chooseMerge(), "arr-merge");
    toolbar.append(selection, move, split, unassign, clear, merge);
    const board = make("div", "arr-board");
    main.append(toolbar, board);
    layout.append(sidebar, main);
    const footer = make("footer", "arr-footer");
    const changeInfo = make("div", "arr-change-info");
    const undoStep = button("撤回这一步", undoPending);
    const discard = button("放弃本次调整", discardPending);
    const undoSaved = button("撤销上次保存", undoLastSaved);
    const showChanges = button("查看前后对照", () => showComparison());
    const rebase = button("按最新分组重新校验", rebasePending);
    rebase.hidden = true;
    const save = button("保存分组", saveGrouping, "arr-primary");
    footer.append(
      changeInfo,
      undoStep,
      discard,
      undoSaved,
      showChanges,
      rebase,
      save,
    );
    dialog.append(header, message, layout, footer);
    document.body.append(dialog);
    dialog.addEventListener("cancel", (e) => {
      e.preventDefault();
      closeEditor();
    });
    chooser = make("dialog", "arr-chooser");
    chooser.id = "grouping-choice";
    chooser.setAttribute("aria-label", "分组操作");
    document.body.append(chooser);
    ui = {
      rebase,
      dialog,
      message,
      search,
      datePicker,
      results,
      board,
      selection,
      move,
      split,
      unassign,
      clear,
      merge,
      changeInfo,
      undoStep,
      discard,
      undoSaved,
      showChanges,
      save,
      close,
    };
  }
  function addGroup(key) {
    if (!workKeys.includes(key)) workKeys.push(key);
    render();
    requestAnimationFrame(() =>
      document
        .querySelector('[data-arr-key="' + CSS.escape(key) + '"]')
        ?.scrollIntoView({ block: "nearest", behavior: "smooth" }),
    );
  }
  function setGroupSelected(key, checked) {
    if (busy) return;
    if (checked) {
      selectedGroups.add(key);
      if (!workKeys.includes(key)) workKeys.push(key);
    } else selectedGroups.delete(key);
    render();
  }
  function groupCheck(g) {
    const label = make("label", "arr-group-check");
    const check = make("input");
    check.type = "checkbox";
    check.disabled = busy;
    check.checked = selectedGroups.has(g.key);
    check.setAttribute("aria-label", "选择整组合并：" + g.title);
    check.onchange = () => setGroupSelected(g.key, check.checked);
    label.append(check, make("span", "", "选整组合并"));
    return label;
  }
  function renderBrowser() {
    ui.results.replaceChildren();
    const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const list = currentGroups
      .filter((g) => {
        if (
          date &&
          !g.indices.some((i) => (photoMap.get(i)?.time || "").startsWith(date))
        )
          return false;
        const hay =
          `${g.title} ${g.indices.map((i) => `${i} ${photoMap.get(i)?.name || ""}`).join(" ")}`.toLowerCase();
        return tokens.every((token) => hay.includes(token));
      })
      .sort(
        (a, b) =>
          Number(workKeys.includes(b.key)) - Number(workKeys.includes(a.key)) ||
          a.title.localeCompare(b.title, "zh"),
      );
    ui.results.append(
      make(
        "p",
        "arr-result-count",
        `${list.length} 组 · 点击图片卡加入右侧工作区`,
      ),
    );
    for (const g of list.slice(0, searchLimit)) {
      const item = make(
        "article",
        "arr-result" + (workKeys.includes(g.key) ? " in-work" : ""),
      );
      const pick = button("", () => addGroup(g.key), "arr-result-pick");
      pick.setAttribute("aria-label", "加入工作区：" + g.title);
      pick.append(
        brief(g),
        make("strong", "", g.title),
        make(
          "small",
          "",
          `${g.indices.length} 张${workKeys.includes(g.key) ? " · 已在工作区" : ""}`,
        ),
      );
      item.append(pick, groupCheck(g));
      ui.results.append(item);
    }
    if (list.length > searchLimit)
      ui.results.append(
        button(
          "再显示30组",
          () => {
            searchLimit += 30;
            renderBrowser();
          },
          "arr-more",
        ),
      );
  }
  function updateTools() {
    const count = photoCount(),
      groupCount = selectedGroups.size;
    ui.close.disabled = busy;
    for (const node of ui.results.querySelectorAll("button,input"))
      node.disabled = busy;
    ui.selection.textContent = `${count} 张照片已选${associationCount() !== count ? `（${associationCount()}处归属）` : ""} · ${groupCount} 个组已勾选`;
    for (const node of [ui.move, ui.split, ui.unassign, ui.clear])
      node.disabled = busy || count === 0;
    ui.merge.disabled = busy || groupCount < 2;
    ui.merge.textContent =
      groupCount >= 2 ? `把 ${groupCount} 组合为一组…` : "合并选中的组…";
    ui.save.disabled = busy || data?.readOnly || !hasChanges();
    ui.save.textContent = busy
      ? "正在处理…"
      : hasChanges()
        ? `保存这 ${operations.length} 步调整`
        : "保存分组";
    ui.undoStep.disabled = busy || !hasChanges();
    ui.discard.disabled = busy || !hasChanges();
    ui.showChanges.disabled = busy || !hasChanges();
    ui.undoSaved.disabled = busy || data?.readOnly || hasChanges() || !canUndo;
    ui.search.disabled = busy;
    ui.datePicker.disabled = busy;
    ui.changeInfo.replaceChildren(
      make(
        "strong",
        "",
        hasChanges() ? `${operations.length} 步尚未保存` : "当前分组已保存",
      ),
      make(
        "small",
        "",
        hasChanges()
          ? "右侧已经显示修改后的分组；保存后可撤销。"
          : "修改只保存在本机。",
      ),
    );
    if (preview?.changes?.length) {
      const names = preview.changes
        .slice(0, 3)
        .map(
          (change) =>
            `${change.title || change.afterTitle || change.key}：${(change.beforeIndices || []).length} → ${(change.afterIndices || []).length} 张`,
        );
      ui.changeInfo.append(
        make(
          "small",
          "",
          names.join("；") + (preview.changes.length > 3 ? "…" : ""),
        ),
      );
    }
  }
  function togglePhoto(groupKey, index) {
    let set = selectedPhotos.get(groupKey);
    if (!set) {
      set = new Set();
      selectedPhotos.set(groupKey, set);
    }
    if (set.has(index)) set.delete(index);
    else set.add(index);
    if (!set.size) selectedPhotos.delete(groupKey);
    renderBoard();
  }
  function renderBoard() {
    ui.board.replaceChildren();
    const groups = byKey();
    workKeys = unique(workKeys).filter((k) => groups.has(k));
    if (!workKeys.length) {
      const empty = make("div", "arr-empty");
      empty.append(
        make("h2", "", "先把要整理的组放在这里"),
        make("p", "", "左侧可以按作品名、文件名或日期找组。"),
        make("ol"),
      );
      for (const line of [
        "照片放错了：点选照片，再点目标组的“移到这里”。",
        "一件作品被拆散：勾选几个组，点“合为一组”。",
        "一组里混了多件：选出其中一件的照片，点“另成一组”。",
      ])
        empty.lastChild.append(make("li", "", line));
      ui.board.append(empty);
    }
    for (const key of workKeys) {
      const g = groups.get(key),
        previous = baseGroups.find((x) => x.key === key);
      const lane = make(
        "article",
        "arr-lane" + (key === "user:unassigned" ? " unassigned" : ""),
      );
      lane.dataset.arrKey = key;
      const head = make("div", "arr-lane-head");
      const title = make("div");
      title.append(
        make("h2", "", g.title),
        make(
          "small",
          "",
          `${g.indices.length} 张${previous && previous.indices.length !== g.indices.length ? ` · 原有 ${previous.indices.length} 张` : !previous ? " · 新组" : ""}`,
        ),
      );
      head.append(
        title,
        button(
          "×",
          () => {
            workKeys = workKeys.filter((x) => x !== key);
            selectedGroups.delete(key);
            selectedPhotos.delete(key);
            render();
          },
          "arr-hide",
        ),
      );
      head.lastChild.setAttribute("aria-label", "从工作区收起：" + g.title);
      const controls = make("div", "arr-lane-controls");
      const all = g.indices.every((i) => selectedPhotos.get(key)?.has(i));
      controls.append(
        groupCheck(g),
        button(all ? "取消选图" : "全选照片", () => {
          if (all) selectedPhotos.delete(key);
          else selectedPhotos.set(key, new Set(g.indices));
          renderBoard();
        }),
        button("改组名", () => chooseRename(g)),
      );
      const target = button(
        `把选中的 ${photoCount()} 张移到这里`,
        () =>
          stage({
            type: "move",
            selections: photoSelections(),
            targetKey: key,
          }),
        "arr-drop",
      );
      target.disabled = busy || !photoCount() || selectedPhotos.has(key);
      target.setAttribute("aria-label", "移动所选照片到：" + g.title);
      const grid = make("div", "arr-photo-grid");
      const limit = expanded.has(key) ? g.indices.length : 24;
      for (const i of g.indices.slice(0, limit)) {
        const p = photoMap.get(i),
          checked = !!selectedPhotos.get(key)?.has(i);
        const tile = make(
          "article",
          "arr-photo" + (checked ? " selected" : ""),
        );
        const select = button(
          "",
          () => togglePhoto(key, i),
          "arr-photo-select",
        );
        select.setAttribute(
          "aria-label",
          `${checked ? "取消选择" : "选择照片"} #${i} ${p?.name || ""}`,
        );
        select.setAttribute("aria-pressed", String(checked));
        select.append(
          img(i),
          make("span", "arr-tick", checked ? "✓" : "+"),
          make("strong", "", "#" + i),
          make("small", "", p?.name || ""),
          make("small", "arr-role", scopeOf(g, i)),
        );
        select.draggable = true;
        select.ondragstart = (event) => {
          if (busy) {
            event.preventDefault();
            return;
          }
          if (!selectedPhotos.get(key)?.has(i)) {
            selectedPhotos.clear();
            selectedPhotos.set(key, new Set([i]));
            tile.classList.add("selected");
            updateTools();
          }
          event.dataTransfer.setData(
            "application/x-artvenn-photos",
            "selected",
          );
          event.dataTransfer.effectAllowed = "move";
          say(`正在拖动 ${photoCount()} 张照片，放到另一个组里。`);
        };
        tile.append(
          select,
          button("放大看", () => inspectPhoto(i), "arr-zoom"),
        );
        grid.append(tile);
      }
      lane.ondragover = (event) => {
        if (photoCount() && !busy && !selectedPhotos.has(key)) {
          event.preventDefault();
          lane.classList.add("drop-active");
          event.dataTransfer.dropEffect = "move";
        }
      };
      lane.ondragleave = (event) => {
        if (!lane.contains(event.relatedTarget))
          lane.classList.remove("drop-active");
      };
      lane.ondrop = (event) => {
        event.preventDefault();
        lane.classList.remove("drop-active");
        if (
          !selectedPhotos.has(key) &&
          event.dataTransfer.types.includes("application/x-artvenn-photos")
        )
          stage({
            type: "move",
            selections: photoSelections(),
            targetKey: key,
          });
      };
      lane.append(head, controls, target, grid);
      if (g.indices.length > limit)
        lane.append(
          button(
            `展开其余 ${g.indices.length - limit} 张`,
            () => {
              expanded.add(key);
              renderBoard();
            },
            "arr-more",
          ),
        );
      if (!g.indices.length)
        lane.append(
          make("p", "arr-empty-group", "照片已移出；这次调整保存前仍可撤回。"),
        );
      ui.board.append(lane);
    }
    updateTools();
  }
  function render() {
    renderBrowser();
    renderBoard();
  }
  function choice(title, text) {
    chooser.replaceChildren();
    chooser.append(
      button("关闭", () => chooser.close(), "arr-choice-close"),
      make("h2", "", title),
    );
    if (text) chooser.append(make("p", "arr-choice-description", text));
    chooser.showModal();
    return chooser;
  }
  function selectionStrip() {
    const strip = make("div", "arr-selection-strip");
    for (const i of unique(photoSelections().flatMap((x) => x.photoIndices))) {
      const cell = make("div");
      cell.append(img(i), make("small", "", "#" + i));
      strip.append(cell);
    }
    return strip;
  }
  function chooseDestination() {
    if (!photoCount()) return;
    const box = choice(
      `把 ${photoCount()} 张照片移到哪一组？`,
      "选中的照片只从你选取的来源组移出；同一张照片在其他物件下的关联保留。",
    );
    box.append(selectionStrip());
    const search = make("input");
    search.type = "search";
    search.placeholder = "搜索目标组名称或照片文件名";
    search.setAttribute("aria-label", "搜索移动目标组");
    const list = make("div", "arr-choice-grid");
    box.append(search, list);
    function results() {
      const q = search.value.trim().toLowerCase();
      list.replaceChildren();
      const matched = currentGroups
        .filter(
          (g) =>
            !selectedPhotos.has(g.key) &&
            `${g.title} ${g.indices.map((i) => photoMap.get(i)?.name).join(" ")}`
              .toLowerCase()
              .includes(q),
        )
        .sort(
          (a, b) =>
            Number(workKeys.includes(b.key)) - Number(workKeys.includes(a.key)),
        );
      for (const g of matched.slice(0, 36)) {
        const pick = button(
          "",
          () => {
            chooser.close();
            stage({
              type: "move",
              selections: photoSelections(),
              targetKey: g.key,
            });
          },
          "arr-choice-card",
        );
        pick.append(
          brief(g),
          make("strong", "", g.title),
          make("small", "", `${g.indices.length} 张 · 移到这组`),
        );
        pick.setAttribute("aria-label", "移动到组：" + g.title);
        list.append(pick);
      }
      if (matched.length > 36)
        list.append(make("p", "", "继续输入名称或文件名可缩小范围。"));
    }
    search.oninput = results;
    results();
  }
  function chooseNewGroup() {
    if (!photoCount()) return;
    const box = choice(
      `选中的 ${photoCount()} 张另成一组`,
      "照片将从当前选取的来源组拆出，组成一个新组。",
    );
    box.append(selectionStrip());
    const input = make("input");
    input.maxLength = 120;
    input.placeholder = "例如：某碑背面，或暂定作品名";
    input.setAttribute("aria-label", "新组名称");
    const apply = button(
      "建立这个新组",
      () => {
        if (!input.value.trim()) {
          input.focus();
          return;
        }
        const title = input.value.trim();
        chooser.close();
        stage({
          type: "new",
          key: "user:" + id(),
          title,
          selections: photoSelections(),
        });
      },
      "arr-primary",
    );
    box.append(field("新组名称", input), apply);
    input.focus();
  }
  function chooseMerge() {
    const selected = [...selectedGroups].map(findGroup).filter(Boolean);
    if (selected.length < 2) return;
    const box = choice(
      `把这 ${selected.length} 组合成一组`,
      "选一个保留的组，再确定合并后的名称。重复的同一张照片在新组里只显示一次。",
    );
    let target = selected[0].key;
    const input = make("input");
    input.maxLength = 120;
    input.value = selected[0].title;
    input.setAttribute("aria-label", "合并后的组名");
    const cards = make("div", "arr-choice-grid");
    for (const g of selected) {
      const card = make("label", "arr-merge-card");
      const radio = make("input");
      radio.type = "radio";
      radio.name = "merge-target";
      radio.value = g.key;
      radio.checked = g.key === target;
      radio.onchange = () => {
        target = g.key;
        input.value = g.title;
      };
      card.append(
        radio,
        make("span", "", "保留此组"),
        brief(g),
        make("strong", "", g.title),
        make("small", "", g.indices.length + " 张"),
      );
      cards.append(card);
    }
    box.append(
      cards,
      field("合并后的组名", input),
      button(
        `合并这 ${selected.length} 组`,
        () => {
          if (!input.value.trim()) {
            input.focus();
            return;
          }
          chooser.close();
          stage({
            type: "merge",
            groupKeys: selected.map((g) => g.key),
            targetKey: target,
            title: input.value.trim(),
          });
        },
        "arr-primary",
      ),
    );
  }
  function chooseRename(g) {
    const box = choice(
      "修改组名",
      "只改这组的显示名称，已有照片和核对资料保留。",
    );
    const input = make("input");
    input.maxLength = 120;
    input.value = g.title;
    input.setAttribute("aria-label", "修改后的组名");
    box.append(
      field("组名", input),
      button(
        "使用这个名称",
        () => {
          if (!input.value.trim()) return;
          chooser.close();
          stage({ type: "rename", groupKey: g.key, title: input.value.trim() });
        },
        "arr-primary",
      ),
    );
  }
  function inspectPhoto(index) {
    const p = photoMap.get(index),
      box = choice(
        `#${index} · ${p?.name || ""}`,
        p?.time || "原始拍摄时间未记录",
      );
    const picture = make("img", "arr-inspection");
    picture.src = "/photo/" + index;
    picture.alt = p?.name || "#" + index;
    box.append(picture, make("p", "", p?.observation || ""));
  }
  function showComparison() {
    const box = choice(
      "这次调整：保存前后对照",
      `${operations.length} 步调整，尚未写入已保存分组。`,
    );
    const before = new Map(baseGroups.map((g) => [g.key, g])),
      after = byKey();
    const keys = unique([...before.keys(), ...after.keys()]).filter((key) => {
      const a = before.get(key),
        b = after.get(key);
      return (
        a?.title !== b?.title ||
        JSON.stringify(a?.indices || []) !== JSON.stringify(b?.indices || [])
      );
    });
    for (const key of keys) {
      const row = make("section", "arr-before-after");
      for (const [label, g] of [
        ["原来", before.get(key)],
        ["修改后", after.get(key)],
      ]) {
        const card = make("div");
        card.append(
          make("h3", "", label),
          make(
            "strong",
            "",
            g?.title ||
              (label === "原来"
                ? "新组（此前不存在）"
                : "此组已合并或移空，照片去向见其他组"),
          ),
          make("p", "", `${g?.indices.length || 0} 张`),
        );
        const images = make("div", "arr-diff-images");
        for (const i of g?.indices || []) {
          const tile = make("div");
          tile.append(img(i), make("small", "", "#" + i));
          images.append(tile);
        }
        card.append(images);
        row.append(card);
      }
      box.append(row);
    }
  }
  async function stage(operation) {
    if (busy) return;
    busy = true;
    renderBoard();
    say("正在预览调整后的分组…");
    const next = [...operations, operation];
    try {
      const result = await api("/api/grouping/preview", payload(next));
      operations = next;
      preview = result;
      currentGroups = result.groups;
      const target =
        operation.targetKey ||
        operation.key ||
        (operation.type === "unassign" ? "user:unassigned" : null);
      if (target && !workKeys.includes(target)) workKeys.push(target);
      selectedPhotos.clear();
      selectedGroups.clear();
      say("已在工作区预览修改结果；点击底部“保存分组”后留存。");
    } catch (error) {
      say(errorMessage(error), true);
    } finally {
      busy = false;
      render();
    }
  }
  async function undoPending() {
    if (busy || !operations.length) return;
    const removed = operations[operations.length - 1];
    const restoreKeys = [
      ...(removed.groupKeys || []),
      ...(removed.selections || []).map((s) => s.groupKey),
    ];
    const next = operations.slice(0, -1);
    busy = true;
    updateTools();
    try {
      if (next.length) {
        preview = await api("/api/grouping/preview", payload(next));
        currentGroups = preview.groups;
      } else {
        currentGroups = structuredClone(baseGroups);
        preview = null;
      }
      operations = next;
      workKeys = unique([...workKeys, ...restoreKeys]);
      selectedPhotos.clear();
      selectedGroups.clear();
      say("已撤回本次最后一步。");
    } catch (error) {
      say(errorMessage(error), true);
    } finally {
      busy = false;
      render();
    }
  }
  function discardPending() {
    if (busy) return;
    workKeys = unique([
      ...workKeys,
      ...operations.flatMap((op) => [
        ...(op.groupKeys || []),
        ...(op.selections || []).map((s) => s.groupKey),
      ]),
    ]);
    operations = [];
    preview = null;
    currentGroups = structuredClone(baseGroups);
    selectedPhotos.clear();
    selectedGroups.clear();
    render();
    say("已恢复到最近保存的分组。");
  }
  async function rebasePending() {
    if (busy) return;
    busy = true;
    updateTools();
    say("正在按最新分组重新校验，保留当前未保存操作…");
    try {
      const latest = await api("/api/data");
      const nextRequestId = id();
      const result = operations.length
        ? await api("/api/grouping/preview", {
            expectedRevision: latest.grouping.revision,
            baseFingerprint: latest.grouping.baseFingerprint,
            requestId: nextRequestId,
            operations,
          })
        : { groups: latest.groups };
      data = latest;
      photoMap = new Map(latest.photos.map((p) => [p.index, p]));
      baseGroups = structuredClone(latest.groups);
      currentGroups = result.groups;
      revision = latest.grouping.revision;
      baseFingerprint = latest.grouping.baseFingerprint;
      canUndo = latest.grouping.canUndo;
      requestId = nextRequestId;
      preview = operations.length ? result : null;
      ui.rebase.hidden = true;
      selectedPhotos.clear();
      selectedGroups.clear();
      say("已按最新分组重新核对；这次调整仍未保存，请看结果再保存。");
    } catch {
      say(
        "当前操作与其他窗口的修改有冲突，未保存操作仍保留。可逐步撤回冲突步骤再重新校验。",
        true,
      );
    } finally {
      busy = false;
      render();
    }
  }
  async function saveGrouping() {
    if (busy || data.readOnly || !operations.length) return;
    busy = true;
    renderBoard();
    say("正在保存分组…");
    try {
      const result = await api("/api/grouping/commit", {
        ...payload(operations),
        previewFingerprint: preview.previewFingerprint,
      });
      currentGroups = result.groups;
      baseGroups = structuredClone(result.groups);
      revision = result.revision;
      baseFingerprint = result.baseFingerprint;
      canUndo = result.canUndo;
      operations = [];
      preview = null;
      requestId = id();
      selectedPhotos.clear();
      selectedGroups.clear();
      say("分组已保存。重新打开仍会保留；需要恢复时可点“撤销上次保存”。");
      window.dispatchEvent(
        new CustomEvent("artvenn-grouping-saved", {
          detail: { focusKey: workKeys.find((k) => findGroup(k)), revision },
        }),
      );
    } catch (error) {
      say(errorMessage(error), true);
    } finally {
      busy = false;
      render();
    }
  }
  async function undoLastSaved() {
    if (busy || operations.length || !canUndo) return;
    busy = true;
    updateTools();
    say("正在恢复上次保存前的分组…");
    try {
      const result = await api("/api/grouping/undo", {
        expectedRevision: revision,
        baseFingerprint,
        requestId: id(),
      });
      currentGroups = result.groups;
      baseGroups = structuredClone(result.groups);
      revision = result.revision;
      baseFingerprint = result.baseFingerprint;
      canUndo = result.canUndo;
      workKeys = unique([
        ...workKeys,
        ...(result.history.find((h) => h.id === result.undoneChangeId)
          ?.changedGroupKeys || []),
      ]);
      requestId = id();
      selectedPhotos.clear();
      selectedGroups.clear();
      say("已撤销上次保存，照片归组已恢复。");
      window.dispatchEvent(
        new CustomEvent("artvenn-grouping-saved", { detail: { revision } }),
      );
    } catch (error) {
      say(errorMessage(error), true);
    } finally {
      busy = false;
      render();
    }
  }
  function closeEditor() {
    if (busy) return;
    if (hasChanges()) {
      const box = choice(
        "还有未保存的分组调整",
        "可以先保存，或只放弃这次尚未保存的调整。",
      );
      box.append(
        button("继续整理", () => chooser.close()),
        button(
          "保存后返回审核",
          async () => {
            chooser.close();
            await saveGrouping();
            if (!operations.length) ui.dialog.close();
          },
          "arr-primary",
        ),
        button("放弃本次调整并返回", () => {
          discardPending();
          chooser.close();
          ui.dialog.close();
        }),
      );
      return;
    }
    ui.dialog.close();
  }
  window.openArtVennGrouping = async (seedKey, seedPhoto) => {
    build();
    if (ui.dialog.open) return;
    ui.dialog.showModal();
    ui.rebase.hidden = true;
    busy = true;
    updateTools();
    say("正在载入已保存分组…");
    ui.board.replaceChildren();
    ui.results.replaceChildren();
    try {
      data = await api("/api/data");
      photoMap = new Map(data.photos.map((p) => [p.index, p]));
      baseGroups = structuredClone(data.groups);
      currentGroups = structuredClone(data.groups);
      operations = [];
      preview = null;
      revision = data.grouping.revision;
      canUndo = data.grouping.canUndo;
      baseFingerprint = data.grouping.baseFingerprint;
      requestId = id();
      selectedPhotos.clear();
      selectedGroups.clear();
      workKeys = seedKey && findGroup(seedKey) ? [seedKey] : [];
      expanded.clear();
      query = "";
      date = "";
      searchLimit = 30;
      ui.search.value = "";
      ui.datePicker.replaceChildren(
        Object.assign(make("option", "", "全部拍摄日期"), { value: "" }),
      );
      for (const day of unique(
        data.photos.map((p) => p.time?.slice(0, 10)).filter(Boolean),
      ).sort())
        ui.datePicker.append(
          Object.assign(make("option", "", day), { value: day }),
        );
      if (seedPhoto && findGroup(seedKey)?.indices.includes(seedPhoto))
        selectedPhotos.set(seedKey, new Set([seedPhoto]));
      say(
        data.readOnly
          ? "当前是只读预览：可以查看分组和调整效果，不会保存。"
          : "选照片可移动、拆组；勾选整个组可合并。修改先预览，保存后也能撤销。",
      );
    } catch {
      say("暂时无法载入分组，请返回审核后重试。", true);
    } finally {
      busy = false;
      if (currentGroups) render();
    }
  };
  if (new URLSearchParams(location.search).get("view") === "groups")
    window.openArtVennGrouping();
  window.addEventListener("beforeunload", (event) => {
    if (ui?.dialog.open && operations.length) {
      event.preventDefault();
      event.returnValue = "";
    }
  });
})();
