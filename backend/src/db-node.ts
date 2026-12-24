import { mkdirSync } from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { MIGRATIONS, type Database, type Row, type Value } from './db.ts';

/** Thin wrapper over the SQLite driver bundled with Node. */
export class NodeDatabase implements Database {
  private readonly db: DatabaseSync;
  private readonly statements = new Map<string, ReturnType<DatabaseSync['prepare']>>();

  constructor(file: string) {
    if (file !== ':memory:') mkdirSync(path.dirname(file), { recursive: true });
    this.db = new DatabaseSync(file);
    this.db.exec('PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA foreign_keys = ON; PRAGMA busy_timeout = 3000;');
    const version = Number((this.db.prepare('PRAGMA user_version').get() as Row).user_version);
    for (let i = version; i < MIGRATIONS.length; i++) {
      this.db.exec(`BEGIN; ${MIGRATIONS[i]}; PRAGMA user_version = ${i + 1}; COMMIT;`);
    }
  }

  private prepare(sql: string) {
    let statement = this.statements.get(sql);
    if (!statement) {
      statement = this.db.prepare(sql);
      this.statements.set(sql, statement);
    }
    return statement;
  }

  run(sql: string, ...params: Value[]): void {
    this.prepare(sql).run(...params);
  }

  get(sql: string, ...params: Value[]): Row | undefined {
    return this.prepare(sql).get(...params) as Row | undefined;
  }

  all(sql: string, ...params: Value[]): Row[] {
    return this.prepare(sql).all(...params) as Row[];
  }

  close(): void {
    this.statements.clear();
    this.db.close();
  }
}
