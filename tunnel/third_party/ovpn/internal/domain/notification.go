package domain

// Notification is used to pass notifications across layers.
type Notification struct {
	// Flags is a bitmask of notification flags.
	Flags NotificationFlags
}

// NotificationFlags is a bitmask of notification flags.
type NotificationFlags uint32

const (
	// NotificationReset indicates a reset event (e.g., soft reset).
	NotificationReset NotificationFlags = 1 << iota
)
