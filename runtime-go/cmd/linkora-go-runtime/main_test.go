package main

import (
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestHealthReportsGoRuntime(t *testing.T) {
	request := httptest.NewRequest(http.MethodGet, "/healthz", nil)
	response := httptest.NewRecorder()
	newHandler().ServeHTTP(response, request)

	if response.Code != http.StatusOK {
		t.Fatalf("health status = %d, want %d", response.Code, http.StatusOK)
	}
	var info runtimeInfo
	if err := json.Unmarshal(response.Body.Bytes(), &info); err != nil {
		t.Fatalf("decode health response: %v", err)
	}
	if info.Status != "ok" || info.Runtime != "go" || info.Version == "" || info.OS == "" || info.Arch == "" {
		t.Fatalf("incomplete runtime information: %+v", info)
	}
}

func TestVersionEndpoint(t *testing.T) {
	request := httptest.NewRequest(http.MethodGet, "/version", nil)
	response := httptest.NewRecorder()
	newHandler().ServeHTTP(response, request)

	if response.Code != http.StatusOK {
		t.Fatalf("version status = %d, want %d", response.Code, http.StatusOK)
	}
	var info runtimeInfo
	if err := json.Unmarshal(response.Body.Bytes(), &info); err != nil {
		t.Fatalf("decode version response: %v", err)
	}
	if info.Runtime != "go" {
		t.Fatalf("runtime = %q, want go", info.Runtime)
	}
}

func TestHealthRejectsOtherMethods(t *testing.T) {
	request := httptest.NewRequest(http.MethodPost, "/healthz", nil)
	response := httptest.NewRecorder()
	newHandler().ServeHTTP(response, request)

	if response.Code != http.StatusMethodNotAllowed {
		t.Fatalf("POST health status = %d, want %d", response.Code, http.StatusMethodNotAllowed)
	}
}

func TestServeShutsDownOnContextCancellation(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- serve(ctx, listener) }()

	endpoint := "http://" + listener.Addr().String() + "/healthz"
	deadline := time.Now().Add(3 * time.Second)
	ready := false
	for time.Now().Before(deadline) {
		response, requestErr := http.Get(endpoint)
		if requestErr == nil {
			response.Body.Close()
			ready = true
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	if !ready {
		cancel()
		t.Fatal("server did not accept a request before the readiness deadline")
	}
	cancel()
	select {
	case err := <-done:
		if err != nil && !errors.Is(err, http.ErrServerClosed) {
			t.Fatalf("server shutdown returned an error: %v", err)
		}
	case <-time.After(6 * time.Second):
		t.Fatal("server did not shut down after context cancellation")
	}
	if response, err := http.Get(endpoint); err == nil {
		response.Body.Close()
		t.Fatal("server accepted a request after shutdown")
	}
}
