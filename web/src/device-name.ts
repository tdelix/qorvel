/** The first one found in what the browser says of itself: most of them name others too, after them. */
const browsers: [RegExp, string][] = [
  [/Edg(e|A|iOS)?\//, 'Edge'],
  [/OPR\//, 'Opera'],
  [/SamsungBrowser\//, 'Samsung Internet'],
  [/(Firefox|FxiOS)\//, 'Firefox'],
  [/(Chrome|CriOS)\//, 'Chrome'],
  [/Safari\//, 'Safari'],
]
const systems: [RegExp, string][] = [
  [/Android/, 'Android'],
  [/iPhone/, 'iPhone'],
  [/iPad/, 'iPad'],
  [/Windows/, 'Windows'],
  [/CrOS/, 'ChromeOS'],
  [/Mac OS X/, 'Mac'],
  [/Linux/, 'Linux'],
]

/** What the other devices of the vault call this browser: names alone, that no language changes. */
export function deviceName(userAgent = navigator.userAgent): string {
  const named = [browsers, systems].flatMap((names) => names.find(([form]) => form.test(userAgent))?.[1] ?? [])
  return named.join(' · ') || 'Web'
}
