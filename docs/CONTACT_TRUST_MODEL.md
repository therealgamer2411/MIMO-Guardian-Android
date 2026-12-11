# MIMO Guardian — Contact Identity and Pairing

## Security model

MIMO Guardian separates message integrity from real-world identity:

- The origin signs the immutable emergency packet.
- The origin ID is the SHA-256 fingerprint of its signing public key.
- Every relay appends a signed, hash-linked hop.
- A locally paired contact pins the exact public key associated with that fingerprint.
- Unknown senders may still be relayed as unverified emergency origins. A relay must not convert an unknown key into a trusted identity.
- Revoking a contact removes the trusted designation. It does not silently delete emergency history or block privacy-minimal forwarding.

## Pairing flow

1. Each device exports a versioned contact QR containing a display name, public key, and SHA-256 fingerprint.
2. The other device scans or imports the QR.
3. The receiving app recalculates the fingerprint from the received public key.
4. The user compares the full fingerprint with the other person through an independent channel or in person.
5. Only after explicit confirmation of the exact fingerprint may the contact be stored as TRUSTED.
6. A mismatch is rejected. Scanning alone never establishes trust.

A QR code is a transport format, not proof of identity. An attacker can replace a QR image; independent fingerprint comparison is therefore mandatory.

## Storage

Trusted contacts are stored locally in Room. Database migration 2 → 3 creates the trusted_contacts table. The record includes the pinned X.509 public key, fingerprint, display name, trust state, and timestamps.

## Current implementation boundary

The QR codec, fingerprint validation, persistent contact repository, explicit fingerprint confirmation gate, revocation state, and trusted-key enforcement in the mesh receive/replay path are implemented.

The user-facing QR scanner/generator screens and a human-readable trusted/unverified badge in the incident UI remain to be implemented. Until those screens exist, contact trust can be exercised through application-layer APIs/tests, not through a complete in-app pairing experience.

## Limitations

- Fingerprint comparison proves continuity of a public key, not a person's legal identity.
- A compromised device can misuse its private key.
- Unknown emergency origins remain eligible for forwarding; this improves reachability but does not establish who sent the alert.
- No relay network can guarantee delivery after force-stop, power loss, radio shutdown, OS restrictions, or physical separation.
