export default class NativeWebSocketClient {
  constructor({ url, token, onError, onConnect, reconnectDelay = 3000 }) {
    this.url = url;
    this.token = token;
    this.onError = onError;
    this.onConnect = onConnect;
    this.reconnectDelay = reconnectDelay;
    this.socket = null;
    this.connected = false;
    this.closed = false;
    this.reconnectTimer = null;
    this.subscriptions = new Map();
    this.initialConnection = null;
  }

  connect() {
    if (this.initialConnection) return this.initialConnection;
    this.initialConnection = new Promise((resolve, reject) => {
      this.resolveInitialConnection = resolve;
      this.rejectInitialConnection = reject;
      this.openSocket();
      this.connectionTimeout = window.setTimeout(() => {
        this.rejectInitialConnection?.(new Error("WebSocket authentication timed out."));
        this.rejectInitialConnection = null;
      }, 15000);
    });
    return this.initialConnection;
  }

  subscribe(destination, onMessage) {
    this.subscriptions.set(destination, onMessage);
    if (this.connected) this.sendFrame({ command: "SUBSCRIBE", destination });
  }

  unsubscribe(destination) {
    this.subscriptions.delete(destination);
    if (this.connected) this.sendFrame({ command: "UNSUBSCRIBE", destination });
  }

  publish(destination, body) {
    if (!this.connected) throw new Error("The WebSocket connection is not authenticated.");
    this.sendFrame({ command: "SEND", destination, body });
  }

  close() {
    this.closed = true;
    this.connected = false;
    window.clearTimeout(this.reconnectTimer);
    window.clearTimeout(this.connectionTimeout);
    this.socket?.close(1000, "Client closed");
    this.socket = null;
  }

  openSocket() {
    if (this.closed) return;
    let socket;
    try {
      socket = new WebSocket(this.url);
    } catch (error) {
      this.failInitialConnection(error);
      this.scheduleReconnect();
      return;
    }
    this.socket = socket;
    socket.onopen = () => {
      try {
        this.sendFrame({ command: "AUTH", token: this.token });
      } catch (error) {
        this.failInitialConnection(error);
        socket.close();
      }
    };
    socket.onmessage = event => this.handleFrame(event.data);
    socket.onerror = () => {
      this.reportError(new Error(
        "Could not connect to the WebSocket server. Check the server URL and allowed browser origins."
      ));
    };
    socket.onclose = event => {
      if (this.socket === socket) this.socket = null;
      this.connected = false;
      if (this.closed) return;
      const detail = event.code === 1008
        ? "The server rejected this WebSocket session (policy/authorization)."
        : `WebSocket closed (${event.code}).`;
      this.reportError(new Error(detail));
      this.scheduleReconnect();
    };
  }

  handleFrame(rawFrame) {
    let frame;
    try {
      frame = JSON.parse(rawFrame);
    } catch (error) {
      this.reportError(new Error("The server sent an invalid WebSocket frame.", { cause: error }));
      return;
    }

    if (frame.command === "CONNECTED") {
      this.connected = true;
      window.clearTimeout(this.connectionTimeout);
      this.rejectInitialConnection = null;
      this.resolveInitialConnection?.();
      this.resolveInitialConnection = null;
      for (const destination of this.subscriptions.keys()) {
        this.sendFrame({ command: "SUBSCRIBE", destination });
      }
      this.onConnect?.();
      return;
    }
    if (frame.command === "MESSAGE") {
      this.subscriptions.get(frame.destination)?.(frame.body);
      return;
    }
    if (frame.command === "ERROR") {
      const error = new Error(frame.message || "The WebSocket server rejected the request.");
      this.failInitialConnection(error);
      this.reportError(error);
    }
  }

  sendFrame(frame) {
    if (!this.socket || this.socket.readyState !== WebSocket.OPEN) {
      throw new Error("The WebSocket connection is not open.");
    }
    this.socket.send(JSON.stringify(frame));
  }

  failInitialConnection(error) {
    if (!this.rejectInitialConnection) return;
    window.clearTimeout(this.connectionTimeout);
    this.rejectInitialConnection(error);
    this.rejectInitialConnection = null;
    this.resolveInitialConnection = null;
  }

  reportError(error) {
    if (this.onError) this.onError(error);
    else console.error("Native WebSocket error:", error);
  }

  scheduleReconnect() {
    if (this.closed || this.reconnectTimer !== null) return;
    this.reconnectTimer = window.setTimeout(() => {
      this.reconnectTimer = null;
      this.openSocket();
    }, this.reconnectDelay);
  }
}
