"""3x-ui v3.13.5 adapter. Never exposes the administrative API to clients."""
import json
import urllib.error
import urllib.parse
import urllib.request


MISSING = object()


class PanelError(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class Panel:
    def __init__(self, base, token):
        u = urllib.parse.urlsplit(base)
        if (
            u.scheme not in ("http", "https") or not u.hostname or u.username
            or u.password or u.query or u.fragment
            or (u.scheme == "http" and u.hostname not in ("127.0.0.1", "::1", "localhost"))
        ):
            raise ValueError("PANEL_BASE_URL must be HTTPS or local loopback HTTP")
        if not token or any(c.isspace() for c in token):
            raise ValueError("PANEL_API_TOKEN required")
        self.api_base = base.rstrip("/") + "/panel/api"
        self.base = self.api_base + "/clients"
        self.token = token
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def request(self, path, body=None, *, missing_ok=False, namespace="clients"):
        if namespace not in ("clients", "inbounds"):
            raise ValueError("unsupported panel namespace")
        req = urllib.request.Request(
            self.api_base + "/" + namespace + path,
            data=json.dumps(body).encode() if body is not None else None,
            headers={"Authorization": "Bearer " + self.token,
                     "Accept": "application/json", "Content-Type": "application/json"},
        )
        try:
            with self.opener.open(req, timeout=12) as response:
                raw = response.read(2_000_001)
            if len(raw) > 2_000_000:
                raise PanelError("panel response too large")
            result = json.loads(raw)
        except (OSError, ValueError, urllib.error.URLError) as exc:
            raise PanelError("panel unavailable") from exc
        if not isinstance(result, dict):
            raise PanelError("invalid panel response")
        if result.get("success") is not True:
            # v3.13.5 formatMsgEnvelope appends the GORM error in parentheses.
            # Do not interpret authentication, network or arbitrary other errors as missing.
            msg = result.get("msg")
            if (missing_ok and result.get("obj") is None and isinstance(msg, str)
                    and (msg.strip().lower() == "record not found"
                         or msg.strip().lower().endswith(" (record not found)"))):
                return MISSING
            raise PanelError("panel operation rejected or partially applied")
        return result.get("obj")

    def lookup(self, email):
        obj = self.request("/get/" + urllib.parse.quote(email, safe=""), missing_ok=True)
        if obj is MISSING:
            return None
        if not isinstance(obj, dict) or not isinstance(obj.get("client"), dict):
            raise PanelError("unexpected client payload")
        return obj

    def create(self, account):
        return self.request("/add", {
            "client": {
                "email": account["panel_email"], "id": account["panel_uuid"],
                "subId": account["sub_id"], "totalGB": account["grant_bytes"],
                "expiryTime": 0, "enable": True, "reset": 0, "resetDay": 0,
                "resetWeekday": 0, "trafficReset": "never",
            },
            "inboundIds": json.loads(account["inbound_ids"]),
        })

    def inbound(self, inbound_id):
        if type(inbound_id) is not int or inbound_id <= 0:
            raise ValueError("invalid inbound ID")
        obj = self.request("/get/" + str(inbound_id), namespace="inbounds")
        if not isinstance(obj, dict) or obj.get("id") != inbound_id:
            raise PanelError("unexpected inbound payload")
        # Only return metadata needed to verify eligibility, never the inbound settings.
        return {"id": inbound_id, "protocol": obj.get("protocol"), "enable": obj.get("enable")}

    def attach(self, email, ids):
        return self.request("/" + urllib.parse.quote(email, safe="") + "/attach",
                            {"inboundIds": sorted(ids)})

    def extend_quota(self, email, add_bytes):
        """Single-client additive v3.13.5 adjustment. Caller MUST journal first.

        Never retry this method automatically. A lost response can follow a
        successful panel operation. No expiry, reset or enable overrides.
        """
        if (not isinstance(email, str) or not email.startswith("avatar-")
                or type(add_bytes) is not int or add_bytes not in (50 * 1024 ** 3, 100 * 1024 ** 3)):
            raise ValueError("invalid payment adjustment")
        return self.request("/bulkAdjust", {"emails": [email], "addBytes": add_bytes})

    def traffic(self, email):
        return self.request("/traffic/" + urllib.parse.quote(email, safe=""))

    def links(self, account):
        obj = self.request("/links/" + urllib.parse.quote(account["panel_email"], safe=""))
        if not isinstance(obj, list):
            raise PanelError("unexpected link payload")
        links = []
        for link in obj:
            if not isinstance(link, str) or len(link) > 32768 or not link.startswith("vless://"):
                continue
            try:
                u = urllib.parse.urlsplit(link)
                # These inbounds are VLESS; never return a URL with another client's UUID.
                if u.username == account["panel_uuid"] and u.hostname and u.port and u.password is None:
                    links.append(link)
            except ValueError:
                continue
        return list(dict.fromkeys(links))
