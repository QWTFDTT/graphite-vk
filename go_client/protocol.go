package main

import (
	"bytes"
	"fmt"
	"github.com/google/uuid"
	"net"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// RequestConfig запрашивает WireGuard конфиг через DTLS-соединение.
func RequestConfig(conn net.Conn, localPort, deviceID, password string, lineage ...string) (string, error) {
	payload := fmt.Sprintf("GETCONF:%s|%s|%s", localPort, deviceID, password)
	if len(lineage) == 2 {
		// Empty device-info field preserves the production server wire format.
		// Legacy servers ignore these extra fields safely.
		payload += "||" + lineage[0] + "|" + lineage[1]
	}
	if _, err := conn.Write([]byte(payload)); err != nil {
		return "", fmt.Errorf("отправка GETCONF: %w", err)
	}

	b := make([]byte, 4096)
	if err := conn.SetReadDeadline(time.Now().Add(45 * time.Second)); err != nil {
		return "", fmt.Errorf("установка дедлайна: %w", err)
	}
	n, err := conn.Read(b)
	_ = conn.SetReadDeadline(time.Time{})
	if err != nil {
		return "", fmt.Errorf("чтение ответа конфига: %w", err)
	}

	// Never hand a control frame or malformed server response to Android as a
	// WireGuard config. It otherwise becomes a one-line BadConfigException.
	resp := strings.TrimSpace(string(b[:n]))
	if resp == "NOCONF" {
		return "", nil
	}

	if strings.HasPrefix(resp, "DENIED:") {
		reason := strings.TrimPrefix(resp, "DENIED:")
		switch reason {
		case "wrong_password":
			return "", fmt.Errorf("FATAL_AUTH: неверный пароль подключения")
		case "expired":
			return "", fmt.Errorf("FATAL_AUTH: срок действия пароля истёк")
		case "device_mismatch":
			return "", fmt.Errorf("FATAL_AUTH: пароль привязан к другому устройству")
		default:
			return "", fmt.Errorf("FATAL_AUTH: доступ запрещён (%s)", reason)
		}
	}

	if _, err := parseWgQuick(resp); err != nil {
		// Do not include response bytes or parser errors containing key values.
		return "", fmt.Errorf("invalid WireGuard configuration response (%d bytes)", n)
	}
	return resp, nil
}

// SendAuth отправляет команду авторизации, чтобы сервер мог связать соединение с устройством
func SendAuth(conn net.Conn, deviceID, password string) error {
	payload := fmt.Sprintf("AUTH:%s|%s", deviceID, password)
	if _, err := conn.Write([]byte(payload)); err != nil {
		return fmt.Errorf("отправка AUTH: %w", err)
	}

	return nil
}

// RequestRawConfig запрашивает у сервера конфигурацию для raw-IP режима
// (без WireGuard) — сервер отвечает "RAWCONF:ip|dns|mtu" (см. server/raw.go
// handleConnRaw). ip пусто на первый вызов, если сервер ещё не назначил его.
func RequestRawConfig(conn net.Conn, deviceID, password string) (ip, dnsCSV string, mtu int, err error) {
	payload := fmt.Sprintf("GETCONF_RAW:%s|%s", deviceID, password)
	if _, err = conn.Write([]byte(payload)); err != nil {
		return "", "", 0, fmt.Errorf("отправка GETCONF_RAW: %w", err)
	}

	b := make([]byte, 4096)
	if err = conn.SetReadDeadline(time.Now().Add(45 * time.Second)); err != nil {
		return "", "", 0, fmt.Errorf("установка дедлайна: %w", err)
	}
	n, readErr := conn.Read(b)
	_ = conn.SetReadDeadline(time.Time{})
	if readErr != nil {
		return "", "", 0, fmt.Errorf("чтение ответа RAWCONF: %w", readErr)
	}

	resp := string(b[:n])
	if resp == "NOCONF" {
		return "", "", 0, nil
	}
	if strings.HasPrefix(resp, "DENIED:") {
		reason := strings.TrimPrefix(resp, "DENIED:")
		switch reason {
		case "wrong_password":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: неверный пароль подключения")
		case "expired":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: срок действия пароля истёк")
		case "device_mismatch":
			return "", "", 0, fmt.Errorf("FATAL_AUTH: пароль привязан к другому устройству")
		default:
			return "", "", 0, fmt.Errorf("FATAL_AUTH: доступ запрещён (%s)", reason)
		}
	}
	if !strings.HasPrefix(resp, "RAWCONF:") {
		return "", "", 0, fmt.Errorf("неожиданный ответ RAWCONF: %q", resp)
	}

	parts := strings.Split(strings.TrimPrefix(resp, "RAWCONF:"), "|")
	if len(parts) != 3 {
		return "", "", 0, fmt.Errorf("некорректный формат RAWCONF: %q", resp)
	}
	mtuVal, convErr := strconv.Atoi(strings.TrimSpace(parts[2]))
	if convErr != nil {
		return "", "", 0, fmt.Errorf("некорректный MTU в RAWCONF: %q", parts[2])
	}
	return strings.TrimSpace(parts[0]), strings.TrimSpace(parts[1]), mtuVal, nil
}

// WorkerAdmissionError is temporary capacity pressure on our VPS, not a bad
// subscription and not a reason to rotate VK credentials or kill other paths.
type WorkerAdmissionError struct{}

func (*WorkerAdmissionError) Error() string {
	return "worker admission: server capacity temporarily occupied"
}

// RequestReady confirms server admission BEFORE publishing config, counting a
// path or dispatching user traffic. Older servers already implement READY_OK.
func RequestReady(conn net.Conn) error {
	if err := conn.SetWriteDeadline(time.Now().Add(15 * time.Second)); err != nil {
		return err
	}
	defer conn.SetWriteDeadline(time.Time{})
	if _, err := conn.Write([]byte("READY")); err != nil {
		return fmt.Errorf("send READY: %w", err)
	}
	if err := conn.SetReadDeadline(time.Now().Add(15 * time.Second)); err != nil {
		return err
	}
	defer conn.SetReadDeadline(time.Time{})
	b := make([]byte, 512)
	n, err := conn.Read(b)
	if err != nil {
		return fmt.Errorf("read READY: %w", err)
	}
	reply := strings.TrimSpace(string(b[:n]))
	switch reply {
	case "READY_OK":
		return nil
	case "DENIED:worker_limit":
		return &WorkerAdmissionError{}
	case "DENIED:wrong_password":
		return fmt.Errorf("FATAL_AUTH: неверный пароль подключения")
	case "DENIED:expired":
		return fmt.Errorf("FATAL_AUTH: срок действия пароля истёк")
	case "DENIED:deactivated":
		return fmt.Errorf("FATAL_AUTH: доступ деактивирован")
	case "DENIED:device_mismatch":
		return fmt.Errorf("FATAL_AUTH: пароль привязан к другому устройству")
	default:
		return fmt.Errorf("invalid READY response (%d bytes)", n)
	}
}

// One unpredictable generation per native process; stable path slots with
// increasing attempts let the production server atomically replace stale paths.
var transportGeneration = uuid.NewString()
var transportAttempts sync.Map

func workerGenerationRef(id int) string {
	value, _ := transportAttempts.LoadOrStore(id, &atomic.Uint64{})
	return fmt.Sprintf("W1:%d:%d", id+1, value.(*atomic.Uint64).Add(1))
}

// RAW's historical server has no READY command. Its existing keepalive pong is
// a backwards-compatible positive admission acknowledgement instead.
func RequestRawReady(conn net.Conn) error {
	if err := conn.SetDeadline(time.Now().Add(15 * time.Second)); err != nil {
		return err
	}
	defer conn.SetDeadline(time.Time{})
	if _, err := conn.Write(bytes.Repeat([]byte{keepaliveByte}, keepaliveMinSize)); err != nil {
		return err
	}
	b := make([]byte, 512)
	n, err := conn.Read(b)
	if err != nil {
		return fmt.Errorf("raw admission: %w", err)
	}
	if n == 1 && b[0] == keepaliveByte {
		return nil
	}
	if bytes.HasPrefix(b[:n], []byte("DENIED:")) {
		return fmt.Errorf("FATAL_AUTH: raw server denied admission")
	}
	return fmt.Errorf("invalid raw admission response (%d bytes)", n)
}
