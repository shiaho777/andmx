export type InstanceRef = { siteId: string; ordinal: number };
export type Row = InstanceRef & { runId: string; [key: string]: any };
export type RunEvent = { type: string; [key: string]: any };
export const keyOf = (ref: InstanceRef) => ref.siteId + "@" + ref.ordinal;

export class Journal {
  private runs = new Map<string, any>();
  private nodes = new Map<string, Map<string, Row>>();
  private actors = new Map<string, Map<string, Row>>();
  private events = new Map<string, RunEvent[]>();

  constructor(
    private save?: (runId: string, json: string) => void,
    source?: string,
  ) {
    if (!source) return;
    const data = JSON.parse(source);
    for (const record of data.runs ?? []) this.runs.set(record.runId, record);
    for (const [runId, items] of data.actors ?? []) this.actors.set(runId, new Map(items));
    for (const [runId, items] of data.nodes ?? []) this.nodes.set(runId, new Map(items));
    this.events = new Map(data.events ?? []);
  }

  toJSON() {
    const rows = (table: Map<string, Map<string, Row>>) =>
      Array.from(table, ([id, values]) => [id, [...values]]);
    return {
      runs: [...this.runs.values()],
      actors: rows(this.actors),
      nodes: rows(this.nodes),
      events: [...this.events],
    };
  }

  private persist(id: string) {
    this.save?.(id, JSON.stringify(this));
  }

  update(id: string, fields: object) {
    this.runs.set(id, { ...this.runs.get(id), runId: id, ...fields });
    this.persist(id);
  }

  record(id: string, event: RunEvent) {
    if (!this.events.has(id)) this.events.set(id, []);
    this.events.get(id)!.push(event);
    this.persist(id);
  }

  private put(rows: Map<string, Map<string, Row>>, row: Row) {
    if (!rows.has(row.runId)) rows.set(row.runId, new Map());
    rows.get(row.runId)!.set(keyOf(row), row);
    this.persist(row.runId);
  }

  putActor(row: Row) {
    this.put(this.actors, row);
  }
  putNode(row: Row) {
    this.put(this.nodes, row);
  }
  getNode(id: string, siteId: string, ordinal: number) {
    return this.nodes.get(id)?.get(keyOf({ siteId, ordinal }));
  }
}
