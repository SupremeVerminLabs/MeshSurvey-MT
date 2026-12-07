package meshsurvey.core.testsupport

import meshsurvey.core.store.IosSqlDriver
import meshsurvey.core.store.SqlDriver

actual fun testDriver(): SqlDriver = IosSqlDriver(":memory:")
