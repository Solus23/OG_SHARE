/** Minimal Prometheus text-format registry (counters plus gauges sampled at scrape time). */
export class Metrics {
  private readonly counters = new Map<string, number>();
  private readonly gauges = new Map<string, () => number>();

  inc(name: string, by = 1): void {
    this.counters.set(name, (this.counters.get(name) ?? 0) + by);
  }

  gauge(name: string, read: () => number): void {
    this.gauges.set(name, read);
  }

  get(name: string): number {
    return this.counters.get(name) ?? this.gauges.get(name)?.() ?? 0;
  }

  render(): string {
    const lines: string[] = [];
    const family = (name: string) => name.replace(/\{.*$/, '');
    let last = '';
    const emit = (name: string, type: string, value: number) => {
      if (family(name) !== last) lines.push(`# TYPE ogshare_${family(name)} ${type}`);
      last = family(name);
      lines.push(`ogshare_${name} ${value}`);
    };
    for (const name of [...this.counters.keys()].sort()) emit(name, 'counter', this.counters.get(name)!);
    for (const name of [...this.gauges.keys()].sort()) emit(name, 'gauge', this.gauges.get(name)!());
    return `${lines.join('\n')}\n`;
  }
}
