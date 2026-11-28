
slug = "google-20240820"
name = "Box (Google Play)"

params = {
  {
    slug = "sensitivity",
    name = "Sensitivity",
    desc = "The higher, the easier the device locks. The default is 1.0.",
    default = 1.0,
    min = 0.1,
    max = 10.0
  }
}

local function mid(lo, hi, s)
  local c = (lo + hi) / 2
  local h = (hi - lo) / 2
  return c - h * s, c + h * s
end

local function anchored(a, hi, s)
  return a, a + (hi - a) * s
end

local function within(v, lo, hi)
  return v >= lo and v <= hi
end

function evaluate(f, p)
  local s = p["sensitivity"]
  if s == nil then s = 1.0 end

  local lo, hi = anchored(9.82, 19, s)
  if not within(f["PRE.max"], lo, hi) then return false end
  lo, hi = mid(9.5, 11, s)
  if not within(f["PRE.RMS"], lo, hi) then return false end
  lo, hi = mid(0.25, 6, s)
  if not within(f["PRE.rangeNorm"], lo, hi) then return false end
  lo, hi = mid(-2, 9.85, s)
  if not within(f["PRE.meanY"], lo, hi) then return false end
  lo, hi = mid(-5, 9.5, s)
  if not within(f["PRE.meanZ"], lo, hi) then return false end
  lo, hi = mid(0.02, 0.6, s)
  if not within(f["PRE.meanJerk"], lo, hi) then return false end
  lo, hi = mid(0.007, 0.7, s)
  if not within(f["PRE.maxJerk"], lo, hi) then return false end
  lo, hi = mid(0.006, 18, s)
  if not within(f["PRE.PCA2var"], lo, hi) then return false end
  lo, hi = mid(0.07, 4, s)
  if not within(f["PRE.Q44"], lo, hi) then return false end
  lo, hi = mid(0.1, 5, s)
  if not within(f["PRE.Q75"], lo, hi) then return false end
  lo, hi = mid(0.15, 8, s)
  if not within(f["PRE.Q94"], lo, hi) then return false end
  lo, hi = mid(1.2, 8, s)
  if not within(f["PRE.qRatio94"], lo, hi) then return false end
  lo, hi = mid(1.0, 2.6, s)
  if not within(f["PRE.qRatio75"], lo, hi) then return false end
  lo, hi = mid(0.5, 18, s)
  if not within(f["PRE.arc"], lo, hi) then return false end

  lo, hi = mid(22, 250, s)
  if not within(f["POST.max"], lo, hi) then return false end
  lo, hi = mid(10.5, 65, s)
  if not within(f["POST.RMS"], lo, hi) then return false end
  lo, hi = mid(2, 12, s)
  if not within(f["POST.rangeNorm"], lo, hi) then return false end
  lo, hi = mid(-10, 28, s)
  if not within(f["POST.meanY"], lo, hi) then return false end
  lo, hi = mid(-9, 18, s)
  if not within(f["POST.meanZ"], lo, hi) then return false end
  lo, hi = mid(0.5, 9, s)
  if not within(f["POST.meanJerk"], lo, hi) then return false end
  lo, hi = mid(0.5, 25, s)
  if not within(f["POST.maxJerk"], lo, hi) then return false end
  lo, hi = mid(15, 1300, s)
  if not within(f["POST.PCA2var"], lo, hi) then return false end
  lo, hi = mid(2.5, 35, s)
  if not within(f["POST.Q44"], lo, hi) then return false end
  lo, hi = mid(3, 40, s)
  if not within(f["POST.Q75"], lo, hi) then return false end
  lo, hi = mid(8, 80, s)
  if not within(f["POST.Q94"], lo, hi) then return false end
  lo, hi = mid(1.3, 15, s)
  if not within(f["POST.qRatio94"], lo, hi) then return false end
  lo, hi = mid(1.1, 4, s)
  if not within(f["POST.qRatio75"], lo, hi) then return false end
  lo, hi = mid(14, 80, s)
  if not within(f["POST.arc"], lo, hi) then return false end

  lo, hi = anchored(6, 350, s)
  if not within(f["DIFF.dRMS"], lo, hi) then return false end

  return true
end
