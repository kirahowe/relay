Filed from phase P2f (2026-11-19). Kind: minor. Lens: architecture.
File: internal/render/hub.go

trimLead is a hand-rolled loop that strips leading spaces around SGR codes, needed only because the status strings are built with a two-space lead and then trimmed. It is fragile (it relies on sgrRE). The branches already build the status with a 'fw' width, so the lead could simply not be added. Fix: Stop prefixing the status strings with spaces and drop trimLead, or file a cleanup issue. Only StatusText output may need it, so check that first.
