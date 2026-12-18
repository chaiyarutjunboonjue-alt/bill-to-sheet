import type { ReceiptData } from './messages';

/**
 * Client-side CSV encoder, used only as an offline fallback. Mirrors
 * backend/src/export/csv.js: UTF-8 BOM, CRLF, RFC 4180 quoting.
 */
export const ITEM_COLUMNS = [
  'receipt_no',
  'issue_date',
  'vendor_name',
  'vendor_tax_id',
  'line_no',
  'description',
  'quantity',
  'unit',
  'unit_price',
  'discount',
  'pre_tax_amount',
  'vat_rate',
  'vat_amount',
  'total_amount',
] as const;

export type ItemRow = Record<(typeof ITEM_COLUMNS)[number], string | number>;

export function flattenItems(data: ReceiptData): ItemRow[] {
  return data.items.map((it) => ({
    receipt_no: data.document.receipt_no ?? '',
    issue_date: data.document.issue_date ?? '',
    vendor_name: data.vendor.name ?? '',
    vendor_tax_id: data.vendor.tax_id ?? '',
    line_no: it.line_no,
    description: it.description,
    quantity: it.quantity,
    unit: it.unit ?? '',
    unit_price: it.unit_price,
    discount: it.discount,
    pre_tax_amount: it.pre_tax_amount,
    vat_rate: it.vat_rate,
    vat_amount: it.vat_amount,
    total_amount: it.total_amount,
  }));
}

export function csvField(value: string | number | null | undefined): string {
  if (value === null || value === undefined) return '';
  let text = typeof value === 'number' ? (Number.isFinite(value) ? String(value) : '') : value;
  if (typeof value === 'string' && /^[=+\-@\t\r]/.test(text)) text = `'${text}`;
  if (/[",\r\n]/.test(text) || /^\s|\s$/.test(text)) return `"${text.replace(/"/g, '""')}"`;
  return text;
}

export function receiptToCsv(data: ReceiptData): string {
  const lines = [ITEM_COLUMNS.map((c) => csvField(c)).join(',')];
  for (const row of flattenItems(data)) lines.push(ITEM_COLUMNS.map((c) => csvField(row[c])).join(','));
  return '\uFEFF' + lines.map((l) => l + '\r\n').join('');
}
