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

export function forgetChoice(name: string): void {
  try {
    localStorage.removeItem(`qorvel.${name}`)
  } catch {
    // There is nothing kept.
  }
}

/** As `saveChoice`, for this page of the browser alone: read again, it is where it was, whatever another one chose meanwhile. */
export const ofPage = {
  read(name: string): string | null {
    try {
      return sessionStorage.getItem(`qorvel.${name}`)
    } catch {
      return null
    }
  },
  /** Null forgets it. */
  save(name: string, value: string | null): void {
    try {
      if (value === null) sessionStorage.removeItem(`qorvel.${name}`)
      else sessionStorage.setItem(`qorvel.${name}`, value)
    } catch {
      // The choice holds until the page is closed.
    }
  },
}

/** Forgets those whose name starts with one of `starts`. */
export function forgetChoices(starts: string[]): void {
  try {
    for (const key of Object.keys(localStorage)) if (starts.some((start) => key.startsWith(`qorvel.${start}`))) localStorage.removeItem(key)
  } catch {
    // There is nothing kept.
  }
}
