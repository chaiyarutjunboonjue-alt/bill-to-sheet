import type { ExportedFile, ReceiptData, ValidationWarning } from './messages';
import { ITEM_COLUMNS, flattenItems, receiptToCsv } from './csv';
import { bytesToBase64 } from './encoding';

/**
 * Offline fallback: build CSV/XLSX in the browser from the last JSON result
 * when the backend export endpoint cannot be reached. SheetJS is loaded lazily
 * so it does not slow down opening the popup.
 */
function stem(data: ReceiptData): string {
  return (data.document.receipt_no ?? 'receipt').replace(/[^A-Za-z0-9._-]+/g, '_').slice(0, 80) || 'receipt';
}

export function localCsv(data: ReceiptData): ExportedFile {
  const bytes = new TextEncoder().encode(receiptToCsv(data));
  return { fileName: `${stem(data)}.csv`, mimeType: 'text/csv;charset=utf-8', base64: bytesToBase64(bytes) };
}

export async function localXlsx(data: ReceiptData, warnings: ValidationWarning[]): Promise<ExportedFile> {
  const XLSX = await import('xlsx');
  const wb = XLSX.utils.book_new();

  const rows = flattenItems(data);
  const items = XLSX.utils.json_to_sheet(rows, { header: [...ITEM_COLUMNS] });
  // Numeric columns are already numbers in `rows`; apply a 2-decimal format to money columns.
  const moneyCols = ['unit_price', 'discount', 'pre_tax_amount', 'vat_amount', 'total_amount'];
  moneyCols.forEach((key) => {
    const c = ITEM_COLUMNS.indexOf(key as (typeof ITEM_COLUMNS)[number]);
    for (let r = 1; r <= rows.length; r++) {
      const cell = items[XLSX.utils.encode_cell({ r, c })];
      if (cell) cell.z = '#,##0.00';
    }
  });
  XLSX.utils.book_append_sheet(wb, items, 'Items');

  const s = data.summary;
  const summaryAoa: (string | number)[][] = [
    ['field', 'value'],
    ['receipt_no', data.document.receipt_no ?? ''],
    ['issue_date', data.document.issue_date ?? ''],
    ['vendor_name', data.vendor.name ?? ''],
    ['vendor_tax_id', data.vendor.tax_id ?? ''],
    ['customer_name', data.customer.name ?? ''],
    ['sub_total', s.sub_total],
    ['discount_total', s.discount_total],
    ['vat_rate', s.vat_rate],
    ['vat_amount', s.vat_amount],
    ['grand_total', s.grand_total],
    ['page', `${data.page.current} of ${data.page.total}`],
    ...warnings.map((w) => [w.code, w.message]),
  ];
  XLSX.utils.book_append_sheet(wb, XLSX.utils.aoa_to_sheet(summaryAoa), 'Summary');

  const out = XLSX.write(wb, { bookType: 'xlsx', type: 'array' }) as ArrayBuffer;
  return {
    fileName: `${stem(data)}.xlsx`,
    mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    base64: bytesToBase64(new Uint8Array(out)),
  };
}
