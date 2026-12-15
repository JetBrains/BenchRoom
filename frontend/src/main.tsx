import React from "react";
import ReactDOM from "react-dom/client";
import { App } from "./App";
import { installGlobalLogging } from "./logger";
// Imported for its side effect: sets data-theme before the first render.
import "./lib/theme";
import "./styles.css";

installGlobalLogging();

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
