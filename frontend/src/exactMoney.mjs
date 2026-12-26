// Monetary strings originate from the authoritative decimal projection, never Number.
export function formatDecimal(value) {
  if (typeof value !== 'string' || value.length > 400 || !/^-?\d+(\.\d+)?$/.test(value)) return null;
  const negative = value.startsWith('-');
  const [integer, fraction = ''] = (negative ? value.slice(1) : value).split('.');
  const grouped = integer.replace(/^0+(?=\d)/, '').replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  const tail = fraction.replace(/0+$/, '');
  return (negative ? '-' : '') + grouped + (tail ? ',' + tail : '');
}

export function formatClp(value) {
  const decimal = formatDecimal(value);
  return decimal === null ? 'No disponible' : '$' + decimal;
}
