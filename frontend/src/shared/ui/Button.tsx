"use client";
import type { ComponentProps } from "react";
import styles from "./ui.module.css";
import "./tokens.css";
export function Button({
  variant = "primary",
  className = "",
  ...props
}: ComponentProps<"button"> & { variant?: "primary" | "secondary" }) {
  return (
    <button
      type="button"
      {...props}
      className={[styles.button, styles[variant], className].join(" ")}
    />
  );
}
