interface TauriCore {
  invoke<T = unknown>(cmd: string, args?: Record<string, unknown>): Promise<T>;
}

interface TauriEvent<T = unknown> {
  payload: T;
}

interface TauriEvents {
  listen<T = unknown>(
    event: string,
    handler: (event: TauriEvent<T>) => void,
  ): Promise<() => void>;
}

interface BootstrapPopover {
  setContent(content: Record<string, string | Element>): void;
  hide(): void;
}

interface BootstrapNamespace {
  Popover: new (
    element: Element,
    options?: Record<string, unknown>,
  ) => BootstrapPopover;
}

interface Window {
  __TAURI__: {
    core: TauriCore;
    event: TauriEvents;
  };
  bootstrap: BootstrapNamespace;
}
