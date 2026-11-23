import { i18n, type MessageDescriptor } from '@lingui/core';

/**
 * Translates a message descriptor in the active language. Before any language is active (unit tests, a module
 * read at import time) it returns the Vietnamese source text instead of throwing like `i18n._` does.
 */
export const translate = (descriptor: MessageDescriptor): string =>
  i18n.locale ? i18n._(descriptor) : (descriptor.message ?? descriptor.id ?? '');
