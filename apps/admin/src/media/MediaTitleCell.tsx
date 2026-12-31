"use client";

import type { ComponentProps } from "react";
import { DefaultCell, useListDrawerContext } from "@payloadcms/ui";

type NativeCellProps = ComponentProps<typeof DefaultCell>;
type TextCellProps = Omit<NativeCellProps, "field"> & {
  field: Extract<NativeCellProps["field"], { type: "text" }>;
};

/**
 * Use Payload's native upload preview with the human description as its label. In a
 * picker the title chooses the picture, as Payload's own first cell does: a link there
 * would leave the form that asked, and lose it.
 */
export const MediaTitleCell = (props: TextCellProps) => {
  const { drawerSlug, onSelect } = useListDrawerContext();
  const picking =
    props.link !== false && drawerSlug !== undefined && onSelect !== undefined;
  return (
    <DefaultCell
      {...props}
      {...(picking
        ? {
            className: "default-cell__first-cell",
            link: false,
            onClick: ({ rowData }) =>
              onSelect({
                collectionSlug: "media",
                doc: rowData,
                docID: rowData.id,
              }),
          }
        : {})}
      field={{ ...props.field, name: "filename" }}
      cellData={
        typeof props.rowData.alt === "string" && props.rowData.alt
          ? props.rowData.alt
          : "未填写图片说明"
      }
    />
  );
};
