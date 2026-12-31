"use client";

import { SelectField, useDocumentInfo } from "@payloadcms/ui";
import type { SelectFieldClientComponent } from "payload";

/** What an image is for is chosen once: its storage place and rules follow from it. */
export const MediaUseField: SelectFieldClientComponent = (props) => {
  const { id } = useDocumentInfo();
  return <SelectField {...props} readOnly={Boolean(id || props.readOnly)} />;
};
