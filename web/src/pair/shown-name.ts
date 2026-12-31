/** A name without the marks that the site puts around names: whoever chose it could otherwise end its own there, and go on with what passes for words of the site. */
export const unquoted = (name: string): string => name.replace(/["\u00ab\u00bb\u201c-\u201f\u2039\u203a\u300c-\u300f\u301d-\u301f\uff02]/g, "'")
