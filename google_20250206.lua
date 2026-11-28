slug = "google-20250206"
name = "Tree (Google Play)"

function evaluate(f)
  if f["PRE.arc"] > 7.0 and f["PRE.Q44"] > 1.6 and f["POST.Q94"] > 15.9 and f["POST.Q75"] > 11.2 and f["peakMinSecondDeriv"] <= -0.6 then return true end
  if f["PRE.meanZ"] > 6.2 and f["PRE.Q44"] <= 1.6 and f["POST.RMS"] > 15.6 and f["POST.Q94"] > 15.9 and f["peakBucket"] > 350.0 then return true end
  if f["PRE.meanZ"] > 6.2 and f["PRE.PCA2var"] > 1.6 and f["PRE.Q44"] <= 1.6 and f["PRE.rangeNorm"] > 1.7 and f["POST.RMS"] > 13.9 and f["POST.Q94"] > 15.9 and f["peakBucket"] <= 350.0 and f["peakMaxFirstDeriv"] > 0.6 and f["peakMinSecondDeriv"] <= -0.5 then return true end
  if f["PRE.meanZ"] > 6.2 and f["PRE.PCA2var"] <= 1.6 and f["PRE.Q44"] <= 1.6 and f["PRE.rangeNorm"] > 1.7 and f["POST.RMS"] > 13.9 and f["POST.Q94"] > 15.9 and f["peakBucket"] <= 350.0 and f["peakMaxFirstDeriv"] > 0.6 and f["peakMaxSecondDeriv"] > 1.5 then return true end
  if f["PRE.meanZ"] > 6.2 and f["PRE.PCA2var"] <= 1.6 and f["PRE.Q44"] <= 1.6 and f["PRE.rangeNorm"] > 1.7 and f["POST.meanY"] > -0.7 and f["POST.RMS"] > 13.9 and f["POST.Q94"] > 15.9 and f["peakBucket"] <= 350.0 and f["peakMaxFirstDeriv"] > 0.6 and f["peakMaxSecondDeriv"] <= 1.5 then return true end
  if (f["PRE.meanZ"] > -1.8 and f["PRE.meanZ"] <= 6.2) and f["PRE.Q44"] <= 1.6 and f["POST.Q94"] > 15.9 and f["peakBucket"] > 350.0 then return true end
  if (f["PRE.meanZ"] > -1.8 and f["PRE.meanZ"] <= 6.2) and f["PRE.arc"] > 0.9 and f["PRE.Q94"] <= 4.5 and f["PRE.Q44"] <= 1.6 and f["PRE.qRatio75"] > 1.2 and f["POST.Q94"] > 15.9 and f["peakBucket"] <= 350.0 then return true end
  if (f["PRE.meanZ"] > -1.8 and f["PRE.meanZ"] <= 6.2) and f["PRE.arc"] <= 0.9 and f["PRE.Q94"] <= 4.5 and f["PRE.Q44"] <= 1.6 and f["POST.meanY"] > 2.0 and f["POST.Q94"] > 15.9 and f["peakBucket"] <= 350.0 then return true end
  if f["PRE.meanZ"] > 5.9 and f["PRE.maxJerk"] <= 0.1 and f["POST.meanY"] > 2.0 and f["POST.RMS"] > 15.4 and f["POST.arc"] > 17.4 and f["POST.Q94"] <= 15.9 and f["POST.Q44"] > 5.0 then return true end
  if (f["PRE.meanZ"] > 5.9 and f["PRE.meanZ"] <= 8.2) and f["PRE.maxJerk"] <= 0.1 and f["POST.meanY"] > 2.0 and f["POST.RMS"] <= 15.4 and f["POST.arc"] > 17.4 and f["POST.Q94"] <= 15.9 and f["POST.Q44"] > 5.0 and f["peakMinSecondDeriv"] <= -0.4 then return true end
  if f["PRE.meanZ"] > 5.9 and f["PRE.maxJerk"] <= 0.1 and f["POST.meanY"] > 2.0 and f["POST.arc"] <= 17.4 and f["POST.Q94"] <= 15.9 and f["POST.Q44"] > 5.0 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.RMS"] > 9.8 and f["PRE.PCA2var"] > 1.6 and f["POST.meanY"] > 0.2 and f["POST.RMS"] > 12.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 and f["peakMinSecondDeriv"] <= -0.7 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] > 3.1 and f["POST.meanY"] > 2.7 and f["POST.meanJerk"] > 1.5 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] > 3.1 and f["POST.meanY"] > 2.7 and f["POST.meanJerk"] <= 1.5 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 and f["POST.Q44"] > 5.3 and f["peakMaxSecondDeriv"] > 0.1 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] > 0.6 and f["POST.RMS"] > 13.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 then return true end
  if (f["PRE.meanZ"] > 0.3 and f["PRE.meanZ"] <= 5.9) and f["PRE.RMS"] > 9.7 and f["PRE.PCA2var"] <= 1.6 and f["PRE.Q94"] > 0.5 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] > 0.6 and f["POST.meanZ"] > 1.1 and f["POST.RMS"] <= 13.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 and f["peakMinSecondDeriv"] <= -0.3 then return true end
  if (f["PRE.meanZ"] > 0.3 and f["PRE.meanZ"] <= 5.9) and f["PRE.RMS"] <= 9.7 and f["PRE.PCA2var"] <= 1.6 and f["PRE.Q94"] > 0.5 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] > 0.6 and f["POST.RMS"] <= 13.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 then return true end
  if (f["PRE.meanZ"] > 0.3 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.Q94"] <= 0.5 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] > 0.6 and f["POST.RMS"] <= 13.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 0.3) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] > 0.6 and f["POST.RMS"] <= 13.8 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 15.9 and f["peakBucket"] > 350.0 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] <= 0.6 and f["POST.PCA2var"] > 19.1 and (f["POST.Q94"] > 13.1 and f["POST.Q94"] <= 15.9) then return true end
  if f["PRE.meanY"] <= 2.5 and (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.PCA2var"] <= 1.6 and f["PRE.qRatio94"] <= 3.1 and f["POST.meanY"] <= 0.6 and f["POST.PCA2var"] > 19.1 and f["POST.Q94"] <= 13.1 then return true end
  if (f["PRE.meanZ"] > -1.1 and f["PRE.meanZ"] <= 5.9) and f["PRE.Q94"] <= 1.1 and f["POST.PCA2var"] <= 19.1 and f["POST.Q94"] <= 15.9 and f["POST.Q75"] > 5.0 then return true end
  return false
end
