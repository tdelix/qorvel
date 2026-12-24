// Choices kept in this browser only. Storage can be refused (private window, blocked cookies): the site then forgets.

export function readChoice(name: string): string | null {
  try {
    return localStorage.getItem(`qorvel.${name}`)
  } catch {
    return null
  }
}

export function saveChoice(name: string, value: string): void {
  try {
    localStorage.setItem(`qorvel.${name}`, value)
  } catch {
    // The choice holds until the page is closed.
  }
}

/** Forgets those whose name starts with one of `starts`. */
export function forgetChoices(starts: string[]): void {
  try {
    for (const key of Object.keys(localStorage)) if (starts.some((start) => key.startsWith(`qorvel.${start}`))) localStorage.removeItem(key)
  } catch {
    // There is nothing kept.
  }
}
