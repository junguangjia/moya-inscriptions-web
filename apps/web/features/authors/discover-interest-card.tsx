"use client";
import type { DiscoverInterestOptions } from "@moya/contracts";
import { setDiscoverPreferences } from "../product-shell/preferences";
import { InterestChoices } from "../settings/discover-recommendations";

export const DiscoverInterestCard = ({
  options,
}: {
  options: DiscoverInterestOptions["options"];
}) => (
  <section className="discover-interest-card" aria-label="兴趣方向">
    <header className="discover-interest-header">
      <h3>想多看些什么？</h3>
      <button
        type="button"
        className="discover-interest-skip"
        onClick={() => setDiscoverPreferences({ dismissed: true })}
      >
        跳过
      </button>
    </header>
    <p className="discover-interest-lead">
      选几个感兴趣的方向，发现页会多安排这类内容，可在设置里修改或关闭。
    </p>
    <InterestChoices options={options} initial={{}} card />
  </section>
);
