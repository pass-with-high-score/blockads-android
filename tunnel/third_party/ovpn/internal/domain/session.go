package domain

// NegotiationState is the state of the session negotiation.
type NegotiationState int

const (
	// S_ERROR means there was some form of protocol error.
	S_ERROR = NegotiationState(iota) - 1

	// S_UNDEF is the undefined state.
	S_UNDEF

	// S_INITIAL means we're ready to begin the three-way handshake.
	S_INITIAL

	// S_PRE_START means we're waiting for acknowledgment from the remote.
	S_PRE_START

	// S_START means we've done the three-way handshake.
	S_START

	// S_SENT_KEY means we have sent the local part of key_source2.
	S_SENT_KEY

	// S_GOT_KEY means we have got the remote part of key_source2.
	S_GOT_KEY

	// S_ACTIVE means the control channel was established.
	S_ACTIVE

	// S_GENERATED_KEYS means the data channel keys have been generated.
	S_GENERATED_KEYS
)

// String maps a NegotiationState to a string.
func (sns NegotiationState) String() string {
	switch sns {
	case S_UNDEF:
		return "S_UNDEF"
	case S_INITIAL:
		return "S_INITIAL"
	case S_PRE_START:
		return "S_PRE_START"
	case S_START:
		return "S_START"
	case S_SENT_KEY:
		return "S_SENT_KEY"
	case S_GOT_KEY:
		return "S_GOT_KEY"
	case S_ACTIVE:
		return "S_ACTIVE"
	case S_GENERATED_KEYS:
		return "S_GENERATED_KEYS"
	case S_ERROR:
		return "S_ERROR"
	default:
		return "S_INVALID"
	}
}

// TunnelInfo holds state about the VPN tunnel that has longer duration
// than a given session. Gathered during handshake and push config.
type TunnelInfo struct {
	// GW is the Route Gateway.
	GW string

	// GW6 is the IPv6 Route Gateway.
	GW6 string

	// IP is the assigned IP.
	IP string

	// IPv6 is the assigned IPv6.
	IPv6 string

	// MTU is the configured MTU pushed by the remote.
	MTU int

	// NetMask is the netmask configured on the TUN interface.
	NetMask string

	// IPv6NetMask is the IPv6 netmask (prefix length).
	IPv6NetMask string

	// PeerID is the peer-id assigned to us by the remote.
	PeerID int
}
