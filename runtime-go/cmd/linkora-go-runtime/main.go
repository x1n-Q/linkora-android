package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"runtime"
	"syscall"
	"time"
)

var (
	runtimeVersion = "dev"
	targetOS       = runtime.GOOS
	targetArch     = runtime.GOARCH
)

type runtimeInfo struct {
	Status  string `json:"status"`
	Runtime string `json:"runtime"`
	Version string `json:"version"`
	OS      string `json:"os"`
	Arch    string `json:"arch"`
}

func newHandler() http.Handler {
	mux := http.NewServeMux()
	info := runtimeInfo{
		Status:  "ok",
		Runtime: "go",
		Version: runtimeVersion,
		OS:      targetOS,
		Arch:    targetArch,
	}
	writeInfo := func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		if err := json.NewEncoder(w).Encode(info); err != nil {
			log.Printf("encode runtime response: %v", err)
		}
	}
	mux.HandleFunc("GET /healthz", writeInfo)
	mux.HandleFunc("GET /version", writeInfo)
	return mux
}

func serve(ctx context.Context, listener net.Listener) error {
	server := &http.Server{
		Handler:           newHandler(),
		ReadHeaderTimeout: 5 * time.Second,
	}
	shutdownDone := make(chan struct{})
	go func() {
		defer close(shutdownDone)
		<-ctx.Done()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if err := server.Shutdown(shutdownCtx); err != nil {
			log.Printf("HTTP shutdown: %v", err)
		}
	}()

	err := server.Serve(listener)
	if errors.Is(err, http.ErrServerClosed) {
		err = nil
	}
	if ctx.Err() != nil {
		<-shutdownDone
	}
	return err
}

func main() {
	showVersion := flag.Bool("version", false, "print the compiled Go runtime target and version")
	logPath := flag.String("log-file", "", "append runtime startup logs to this file instead of stderr")
	defaultAddress := os.Getenv("LINKORA_GO_LISTEN_ADDR")
	if defaultAddress == "" {
		defaultAddress = "127.0.0.1:39876"
	}
	listenAddress := flag.String("listen", defaultAddress, "TCP address for the loopback HTTP listener")
	flag.Parse()
	if *showVersion {
		fmt.Printf("go%s %s/%s\n", runtimeVersion, targetOS, targetArch)
		return
	}
	if *logPath != "" {
		logFile, err := os.OpenFile(*logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o600)
		if err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		defer logFile.Close()
		log.SetOutput(logFile)
	}

	listener, err := net.Listen("tcp", *listenAddress)
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	log.Printf("LISTEN_ADDR=%s", listener.Addr())
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	if err := serve(ctx, listener); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
