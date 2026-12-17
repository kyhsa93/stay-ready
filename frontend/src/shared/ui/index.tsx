"use client";
import { useId, useRef, type ComponentProps, type ReactNode } from "react";
import "./tokens.css";
import styles from "./ui.module.css";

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

export function Badge({
  tone,
  children,
}: {
  tone: "ready" | "normal" | "urgent" | "watch";
  children: ReactNode;
}) {
  return (
    <b className={styles.badge} data-tone={tone}>
      {children}
    </b>
  );
}

export function Table({
  caption,
  children,
}: {
  caption: string;
  children: ReactNode;
}) {
  return (
    <table className={styles.table}>
      <caption>{caption}</caption>
      {children}
    </table>
  );
}

export function ConfirmDialog({
  trigger,
  title,
  children,
  onConfirm,
  pending = false,
}: {
  trigger: string;
  title: string;
  children: ReactNode;
  onConfirm: () => void;
  pending?: boolean;
}) {
  const id = useId();
  const dialog = useRef<HTMLDialogElement>(null);
  const opener = useRef<HTMLButtonElement>(null);
  const dismiss = useRef<HTMLButtonElement>(null);
  const confirm = useRef<HTMLButtonElement>(null);
  return (
    <>
      <Button
        ref={opener}
        aria-haspopup="dialog"
        onClick={() => {
          dialog.current?.showModal();
          dismiss.current?.focus();
        }}
      >
        {trigger}
      </Button>
      <dialog
        ref={dialog}
        aria-labelledby={id}
        className={styles.modal}
        onClose={() => opener.current?.focus()}
        onCancel={(event) => {
          if (pending) event.preventDefault();
        }}
        onKeyDown={(event) => {
          if (event.key === "Escape") {
            event.preventDefault();
            if (!pending) dialog.current?.close();
            return;
          }
          if (event.key !== "Tab") return;
          if (pending) {
            event.preventDefault();
            return;
          }
          if (event.shiftKey && event.target === dismiss.current) {
            event.preventDefault();
            confirm.current?.focus();
          }
          if (!event.shiftKey && event.target === confirm.current) {
            event.preventDefault();
            dismiss.current?.focus();
          }
        }}
      >
        <h2 id={id}>{title}</h2>
        <div className={styles.body}>{children}</div>
        <div className={styles.actions}>
          <Button
            ref={dismiss}
            variant="secondary"
            aria-disabled={pending}
            onClick={() => {
              if (!pending) dialog.current?.close();
            }}
          >
            취소
          </Button>
          <Button
            ref={confirm}
            aria-disabled={pending}
            onClick={() => {
              if (!pending) onConfirm();
            }}
          >
            <span aria-live="polite">{pending ? "승인 요청 중" : "승인"}</span>
          </Button>
        </div>
      </dialog>
    </>
  );
}
