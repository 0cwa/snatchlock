# Attribution and provenance

SnatchLock's README credits Private Lock by wesaphzt, itself inspired by
PluckLockEx and PluckLock, and states that some manifest files were copied
from Private Lock. Private Lock's upstream repository is
https://github.com/wesaphzt/privatelock and its README declares GPL v3.0.
The exact source revision and copied-file mapping are not recorded in this
repository and remain to be established. The GPL version 3 text is in LICENSE;
the Free Software Foundation publishes it at https://www.gnu.org/licenses/gpl-3.0.html.

SnatchLock bundles the original Box (`google_20240820.lua`) and Tree
(`google_20250206.lua`) classifiers. Upstream describes them as reverse-engineered
from Google Play Services. The original SnatchLock author reports that they
verified the process used to produce these models was lawful. We are republishing
the original Lua files unchanged. The Tree model's rule file and generator are
included in the repository.

The default baseline is an independently authored threshold rule using documented
maximum acceleration features. Its thresholds have not been validated for
real-world theft detection.
