export const common = `
declare const args: Record<string, any>
declare const run: { id: string; resumedFrom?: string }
declare function log(...items: unknown[]): void
declare const files: {
  read(path: string, options?: unknown): Promise<string>
  glob(pattern: string, options?: unknown): Promise<string[]>
  grep(pattern: string, options?: unknown): Promise<any[]>
}
declare const git: {
  changedFiles(base?: string): Promise<string[]>
  diff(base?: string, path?: string): Promise<string>
  status(): Promise<any>
  log(count?: number): Promise<any[]>
}
declare const world: {
  run(cmd: string, argv?: string[], options?: { timeoutMs?: number }): Promise<{ stdout: string, stderr: string, exitCode: number }>
}
`;
export const workflow = `
interface Actor {
  ask<T = string>(instructions: string): Promise<T>
}
declare function model(name: string): string
declare function agent(name?: string, options?: { system?: string, model?: string, [key:string]: unknown } | string): Actor
declare function phase(name: string): void
declare function report(item: unknown, artifactId?: string): void
declare function hole<T>(name: string, body?: string | (() => T | Promise<T>)): Promise<T>
interface ArtifactRef { id: string; version: number; uri: string; kind: string }
declare const artifact: {
  markdown(id: string, content: string, options?: unknown): Promise<ArtifactRef>
  file(id: string, path: string, options?: unknown): Promise<ArtifactRef>
  html(id: string, content: string, options?: unknown): Promise<ArtifactRef>
  metrics(id: string, spec: unknown): void
  chart(id: string, spec: unknown): void
  table(id: string, spec: unknown): void
}
`;
