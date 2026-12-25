// @vitest-environment jsdom
import { createElement } from "react";
import type { ReactNode } from "react";
import type {
  PublicationPolicyState,
  WorkPublishingSettings,
} from "@moya/contracts/internal/community-operator";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const runtime = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const require = createRequire(
    join(import.meta.dirname, "../../../apps/admin/"),
  );
  return {
    ui: realpathSync(require.resolve("@payloadcms/ui")),
    call: vi.fn(),
    openModal: vi.fn(),
    failWorkRead: false,
  };
});
vi.mock(runtime.ui, () => ({
  SetStepNav: () => null,
  useModal: () => ({ openModal: runtime.openModal, closeModal: vi.fn() }),
  // Mounted only when the save confirmation is offered at all.
  ConfirmationModal: ({ modalSlug }: { modalSlug: string }) =>
    createElement("div", { "data-confirmation-modal": modalSlug }),
}));
vi.mock("admin/community-api", async (original) => ({
  ...(await original<object>()),
  call: runtime.call,
}));

import { ReadOnlyProvider } from "admin/workspace-read-only";
import { CommunitySettingsClient } from "admin/community-settings-client";

const MEBIBYTE = 1024 * 1024;
const policyState: PublicationPolicyState = {
  policy: "PRE_MODERATION",
  updatedAt: "2026-10-01T00:00:00Z",
  updatedBy: "synthetic-owner",
};
const workSettings: WorkPublishingSettings = {
  policy: "DIRECT_PUBLICATION",
  maxItemsPerWork: 20,
  originalItemMaxBytes: 512 * MEBIBYTE,
  standardComponentMaxBytes: 64 * MEBIBYTE,
  ordinaryAccountCapacityBytes: 10 * 1024 * MEBIBYTE,
  ownerAccountCapacityBytes: 100 * 1024 * MEBIBYTE,
  maxActiveDrafts: 50,
  dailyNewWorkLimit: 20,
  historyLimit: 20,
  trashRetentionDays: 30,
  orphanGraceDays: 7,
  unsavedSessionLeaseMinutes: 60,
  version: 3,
  updatedAt: "2026-10-02T00:00:00Z",
  updatedBy: "synthetic-owner",
};
const READS = ["read-policy", "read-work-publishing-settings"];

const page = (readOnly: boolean | undefined) => {
  const client = createElement(CommunitySettingsClient, {
    workPublishing: true,
  });
  return readOnly === undefined
    ? client
    : createElement(ReadOnlyProvider, { readOnly, children: client });
};
const ready = async (node: ReactNode) => {
  const view = render(node);
  await screen.findByText("当前：先审后发");
  await screen.findByText(/版本 3/u);
  return view;
};
const policyOptions = () => [
  ...document.querySelectorAll<HTMLButtonElement>("[data-policy-option]"),
];
const workPolicyOptions = () => [
  ...document.querySelectorAll<HTMLButtonElement>("[data-work-policy-option]"),
];
const limitInputs = () => [
  ...document.querySelectorAll<HTMLInputElement>("[data-work-limit]"),
];
const calledNames = () => runtime.call.mock.calls.map(([name]) => name);

beforeEach(() => {
  runtime.failWorkRead = false;
  runtime.call.mockImplementation(async (name: string, input?: unknown) => {
    if (name === "read-policy") return policyState;
    if (name === "read-work-publishing-settings") {
      if (runtime.failWorkRead) {
        runtime.failWorkRead = false;
        throw new Error("synthetic read failure");
      }
      return workSettings;
    }
    if (name === "set-policy") return { ...policyState, ...(input as object) };
    throw new Error(`Unexpected synthetic request: ${name}`);
  });
});
afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe("community settings for a read-only reviewer (#441)", () => {
  it("shows both settings but offers no switch, edit, save or confirmation", async () => {
    await ready(page(true));

    expect(screen.getByRole("note").textContent).toBe(
      "审核员只能查看，不能修改。",
    );
    expect(
      document
        .querySelector("[data-policy-current]")
        ?.getAttribute("data-policy-current"),
    ).toBe("PRE_MODERATION");
    expect(policyOptions()).toHaveLength(2);
    for (const option of policyOptions()) expect(option.disabled).toBe(true);
    expect(workPolicyOptions()).toHaveLength(2);
    for (const option of workPolicyOptions())
      expect(option.disabled).toBe(true);
    // Limits stay legible (readOnly, not greyed out) and show stored values.
    expect(limitInputs()).toHaveLength(11);
    for (const input of limitInputs()) expect(input.readOnly).toBe(true);
    expect(
      (
        document.querySelector(
          '[data-work-limit="maxItemsPerWork"]',
        ) as HTMLInputElement | null
      )?.value,
    ).toBe("20");
    expect(screen.queryByRole("button", { name: /保存/u })).toBeNull();
    expect(screen.queryByRole("button", { name: "放弃更改" })).toBeNull();
    expect(screen.queryByRole("button", { name: /重试/u })).toBeNull();
    expect(document.querySelector("[data-confirmation-modal]")).toBeNull();

    // Even a forced click, edit and submit never reaches a write.
    fireEvent.click(policyOptions()[1]!);
    fireEvent.click(workPolicyOptions()[1]!);
    const first = limitInputs()[0]!;
    fireEvent.change(first, { target: { value: "5" } });
    fireEvent.submit(first.closest("form")!);
    expect(runtime.openModal).not.toHaveBeenCalled();
    expect([...new Set(calledNames())].sort()).toEqual(READS);
  });

  it("lets a reviewer retry a failed load, which only re-reads", async () => {
    runtime.failWorkRead = true;
    render(page(true));
    const retry = await screen.findByRole("button", { name: "重试" });
    fireEvent.click(retry);
    await screen.findByText(/版本 3/u);
    expect(screen.queryByRole("button", { name: /保存/u })).toBeNull();
    // Effects run child-first, so compare the calls regardless of order.
    expect(calledNames().sort()).toEqual([
      "read-policy",
      "read-work-publishing-settings",
      "read-work-publishing-settings",
    ]);
  });

  it.each([
    ["without a provider", undefined],
    ["with readOnly false", false],
  ] as const)(
    "keeps every write control for the Owner (%s)",
    async (_label, readOnly) => {
      await ready(page(readOnly));

      expect(screen.queryByRole("note")).toBeNull();
      expect(policyOptions()).toHaveLength(2);
      for (const option of policyOptions()) expect(option.disabled).toBe(false);
      for (const option of workPolicyOptions())
        expect(option.disabled).toBe(false);
      expect(limitInputs()).toHaveLength(11);
      for (const input of limitInputs()) expect(input.readOnly).toBe(false);
      expect(
        screen.getByRole("button", { name: "保存作品发布设置…" }),
      ).toBeTruthy();
      expect(screen.getByRole("button", { name: "放弃更改" })).toBeTruthy();
      expect(
        document
          .querySelector("[data-confirmation-modal]")
          ?.getAttribute("data-confirmation-modal"),
      ).toBe("community-work-settings-confirm");

      fireEvent.click(policyOptions()[0]!);
      await screen.findByText(/已切换为「直接发布」/u);
      expect(runtime.call).toHaveBeenCalledWith("set-policy", {
        policy: "DIRECT_PUBLICATION",
      });
    },
  );
});
