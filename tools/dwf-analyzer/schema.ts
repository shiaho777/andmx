import ts from "typescript";

export function schemaFor(checker: ts.TypeChecker, node: ts.TypeNode) {
  const seen = new Set<ts.Type>();
  function visit(type: ts.Type): object {
    if (seen.has(type) || seen.size >= 24) throw new Error("Recursive or excessively deep result type");
    seen.add(type);
    try {
      if (type.isLiteral()) return { const: type.value };
      if (type.flags & ts.TypeFlags.Boolean) return { type: "boolean" };
      if (type.isUnion())
        return { anyOf: type.types.filter((t) => !(t.flags & ts.TypeFlags.Undefined)).map(visit) };
      if (type.flags & ts.TypeFlags.StringLike) return { type: "string" };
      if (type.flags & ts.TypeFlags.NumberLike) return { type: "number" };
      if (type.flags & ts.TypeFlags.BooleanLiteral) return { const: checker.typeToString(type) === "true" };
      if (type.flags & ts.TypeFlags.Null) return { type: "null" };
      if (checker.isArrayType(type))
        return { type: "array", items: visit(checker.getTypeArguments(type as ts.TypeReference)[0]) };
      if (checker.isTupleType(type)) {
        const items = checker.getTypeArguments(type as ts.TypeReference).map(visit);
        return { type: "array", prefixItems: items, minItems: items.length, maxItems: items.length };
      }
      if (type.flags & ts.TypeFlags.Object || type.isIntersection()) {
        const properties = Object.create(null);
        const required: string[] = [];
        for (const prop of type.getProperties()) {
          properties[prop.name] = visit(checker.getTypeOfSymbolAtLocation(prop, node));
          if (!(prop.flags & ts.SymbolFlags.Optional)) required.push(prop.name);
        }
        const index = type.getStringIndexType();
        return { type: "object", properties, required, additionalProperties: index ? visit(index) : false };
      }
      throw new Error("Unsupported result type " + checker.typeToString(type));
    } finally {
      seen.delete(type);
    }
  }
  return visit(checker.getTypeFromTypeNode(node));
}
