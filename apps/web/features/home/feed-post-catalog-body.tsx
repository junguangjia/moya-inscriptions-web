"use client";

import { useLayoutEffect, useRef, useState } from "react";
import styles from "./home-screen.module.css";

const TRANSCRIPTION_PREFIX = "释文：";
const CATALOG_COLLAPSED_LINES = 2;

/** Slice collapsed screen-reader text cleanly at Unicode code points. */
const collapsedCatalogOpening = (
  value: string,
  prefix: string,
  element?: HTMLParagraphElement,
  lineHeight?: number,
): string => {
  if (value === "") return "";
  const characters = Array.from(value);
  let count = Math.min(160, Math.max(1, characters.length - 1));
  const textNode = element?.lastChild;
  if (
    element !== undefined &&
    textNode?.nodeType === Node.TEXT_NODE &&
    lineHeight !== undefined
  ) {
    const range = document.createRange();
    if (typeof range.getBoundingClientRect === "function") {
      const offsets = [0];
      for (const character of characters) {
        offsets.push(offsets[offsets.length - 1]! + character.length);
      }
      const bottom =
        element.getBoundingClientRect().top +
        lineHeight * CATALOG_COLLAPSED_LINES +
        1;
      let low = 0;
      let high = characters.length;
      range.setStart(textNode, 0);
      while (low < high) {
        const middle = Math.ceil((low + high) / 2);
        range.setEnd(textNode, offsets[middle]!);
        if (range.getBoundingClientRect().bottom <= bottom) low = middle;
        else high = middle - 1;
      }
      count = Math.min(count, low);
    }
  }
  return `${prefix}${characters.slice(0, count).join("").trimEnd()}…`;
};

/**
 * Collapsible Catalog reading excerpt for phone single-column posts. Renders
 * directly from already-loaded card fields with zero scroll-time requests.
 */
export const FeedPostCatalogBody = ({
  id,
  text,
  isTranscription,
  label,
  expanded,
  onOverflowChange,
  onOpen,
}: {
  readonly id: string;
  readonly text: string;
  readonly isTranscription: boolean;
  readonly label: string;
  readonly expanded: boolean;
  readonly onOverflowChange: (overflow: boolean) => void;
  readonly onOpen?:
    ((opener: HTMLButtonElement, pointer: boolean) => void) | undefined;
}) => {
  const textRef = useRef<HTMLParagraphElement>(null);
  const prefix = isTranscription ? TRANSCRIPTION_PREFIX : "";
  const fullAccessibleText = `${prefix}${text}`;
  const [measurement, setMeasurement] = useState<{
    readonly text: string;
    readonly overflow: boolean;
    readonly opening: string;
  }>();

  useLayoutEffect(() => {
    const element = textRef.current;
    if (element === null) return;
    const measure = () => {
      const lineHeight = Number.parseFloat(
        getComputedStyle(element).lineHeight,
      );
      if (
        text === "" ||
        (Number.isFinite(lineHeight) &&
          lineHeight > 0 &&
          element.clientWidth > 0 &&
          element.scrollHeight > 0)
      ) {
        const overflow =
          text !== "" &&
          element.scrollHeight > lineHeight * CATALOG_COLLAPSED_LINES + 1;
        const opening = overflow
          ? collapsedCatalogOpening(text, prefix, element, lineHeight)
          : fullAccessibleText;
        setMeasurement((previous) =>
          previous?.text === fullAccessibleText &&
          previous.overflow === overflow &&
          previous.opening === opening
            ? previous
            : { text: fullAccessibleText, overflow, opening },
        );
        onOverflowChange(overflow);
      }
    };
    measure();
    const observer =
      typeof ResizeObserver === "undefined"
        ? null
        : new ResizeObserver(measure);
    observer?.observe(element);
    let active = true;
    void document.fonts?.ready.then(() => {
      if (active) measure();
    });
    window.addEventListener("resize", measure);
    return () => {
      active = false;
      observer?.disconnect();
      window.removeEventListener("resize", measure);
    };
  }, [text, prefix, fullAccessibleText, expanded, onOverflowChange]);

  const accessibleText =
    measurement?.text === fullAccessibleText
      ? measurement.opening
      : fullAccessibleText;

  return (
    <div
      className={styles.postBody}
      data-feed-post-body-collapsed={!expanded ? "" : undefined}
      data-feed-post-catalog-body=""
      id={id}
    >
      <div className={styles.postBodyFrame}>
        <p
          ref={textRef}
          className={styles.postCatalogBodyText}
          data-card-excerpt=""
          aria-hidden={!expanded ? true : undefined}
        >
          {isTranscription ? (
            <span
              className={styles.postTranscriptionTag}
              data-feed-post-transcription-tag=""
            >
              {TRANSCRIPTION_PREFIX}
            </span>
          ) : null}
          {text}
        </p>
        {!expanded && accessibleText !== "" ? (
          <p className="yoyi-visually-hidden">{accessibleText}</p>
        ) : null}
        {onOpen === undefined ? null : (
          <button
            aria-label={`查看${label}详情`}
            className={styles.postBodyOpen}
            data-feed-post-body-open=""
            onClick={(event) => onOpen(event.currentTarget, event.detail !== 0)}
            type="button"
          />
        )}
      </div>
    </div>
  );
};
