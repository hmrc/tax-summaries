/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package common.controllers

import cats.data.EitherT
import cats.instances.future.*
import common.controllers.auth.FakeAuthJourney
import common.models.AtsYears
import common.services.AtsYearsService
import common.utils.{ATSErrorHandler, BaseSpec}
import org.apache.pekko.stream.Materializer
import org.mockito.ArgumentMatchers.{any, eq as eqTo}
import org.mockito.Mockito.{reset, when}
import play.api.http.Status.{BAD_GATEWAY, INTERNAL_SERVER_ERROR, NOT_FOUND, OK}
import play.api.libs.json.Json
import play.api.test.FakeRequest
import play.api.test.Helpers.{contentAsJson, defaultAwaitTimeout, status, stubControllerComponents}
import uk.gov.hmrc.http.UpstreamErrorResponse

import scala.concurrent.{ExecutionContext, Future}

class AtsYearsControllerSpec extends BaseSpec {

  private implicit val mat: Materializer         = app.materializer
  private implicit lazy val ec: ExecutionContext = inject[ExecutionContext]

  private val mockService = mock[AtsYearsService]
  private val cc          = stubControllerComponents()

  private def sut = new AtsYearsController(mockService, FakeAuthJourney, inject[ATSErrorHandler], cc)(
    cc.executionContext
  )

  private def call = sut.getAtsYears(Some("nino"), Some("utr"), true, true, 2024, 2024, 4)(FakeRequest())

  override def beforeEach(): Unit = {
    super.beforeEach()
    reset(mockService)
  }

  "AtsYearsController.getAtsYears" must {

    "return the years as json" in {
      val years = AtsYears("utr", "John", "Smith", List(2021), List(2022, 2023, 2024))
      when(
        mockService.getAtsYears(
          eqTo(Some("nino")),
          eqTo(Some("utr")),
          eqTo(true),
          eqTo(true),
          eqTo(2024),
          eqTo(2024),
          eqTo(4)
        )(any(), any())
      )
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](years))

      status(call) mustBe OK
      contentAsJson(call) mustBe Json.toJson(years)
    }

    "return NOT_FOUND when the service returns NOT_FOUND" in {
      when(mockService.getAtsYears(any(), any(), any(), any(), any(), any(), any())(any(), any()))
        .thenReturn(EitherT.leftT[Future, AtsYears](UpstreamErrorResponse("NotFound", NOT_FOUND)))

      status(call) mustBe NOT_FOUND
    }

    "return BAD_GATEWAY when the service fails with a 5xx" in {
      when(mockService.getAtsYears(any(), any(), any(), any(), any(), any(), any())(any(), any()))
        .thenReturn(EitherT.leftT[Future, AtsYears](UpstreamErrorResponse("InternalServer", INTERNAL_SERVER_ERROR)))

      status(call) mustBe BAD_GATEWAY
    }
  }
}
