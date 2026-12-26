export function validate(schema: any, value: unknown, path = "$"): string[] {
  if (!schema) return [];
  const invalid = (expected: string) => [path + " must be " + expected];
  if (Object.prototype.hasOwnProperty.call(schema, "const"))
    return value === schema.const ? [] : invalid(JSON.stringify(schema.const));
  if (schema.anyOf)
    return schema.anyOf.some((s: unknown) => !validate(s, value, path).length)
      ? []
      : invalid("one of the declared alternatives");
  if (schema.type === "array") {
    if (!Array.isArray(value) || value.length < schema.minItems || value.length > schema.maxItems)
      return invalid("an array of the declared size");
    return value.flatMap((v, i) =>
      validate(schema.prefixItems?.[i] ?? schema.items, v, path + "[" + i + "]"),
    );
  }
  if (schema.type === "object") {
    if (!value || typeof value !== "object" || Array.isArray(value)) return invalid("an object");
    const errors = (schema.required ?? [])
      .filter((k: string) => !Object.prototype.hasOwnProperty.call(value, k))
      .map((k: string) => path + "." + k + " is required");
    for (const [key, item] of Object.entries(value)) {
      const field = Object.prototype.hasOwnProperty.call(schema.properties, key)
        ? schema.properties[key]
        : schema.additionalProperties;
      if (field === false) errors.push(path + "." + key + " is unexpected");
      else errors.push(...validate(field, item, path + "." + key));
    }
    return errors;
  }
  return (value === null ? "null" : typeof value) === schema.type ? [] : invalid(schema.type);
}
