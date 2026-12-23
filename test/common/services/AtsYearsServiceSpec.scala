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

package common.services

import cats.data.EitherT
import cats.instances.future.*
import common.models.AtsYears
import common.utils.BaseSpec
import common.utils.TestConstants.*
import org.mockito.ArgumentMatchers.{any, eq as eqTo}
import org.mockito.Mockito.*
import paye.models.PayeAtsMiddleTier
import paye.services.NpsService
import play.api.http.Status.{INTERNAL_SERVER_ERROR, NOT_FOUND}
import play.api.libs.json.Json
import play.api.mvc.{AnyContentAsEmpty, Request}
import play.api.test.FakeRequest
import sa.services.SAService
import uk.gov.hmrc.http.UpstreamErrorResponse

import scala.concurrent.{ExecutionContext, Future}

class AtsYearsServiceSpec extends BaseSpec {

  private implicit lazy val ec: ExecutionContext                = inject[ExecutionContext]
  private implicit val request: Request[AnyContentAsEmpty.type] = FakeRequest()

  private val npsService = mock[NpsService]
  private val saService  = mock[SAService]
  private val service    = new AtsYearsService(npsService, saService)

  private val nino = testNino
  private val utr  = testUtr

  private val endYear       = 2024
  private val numberOfYears = 4
  private val allYears      = List(2021, 2022, 2023, 2024)

  private def paye(years: Int*): EitherT[Future, UpstreamErrorResponse, List[PayeAtsMiddleTier]] =
    EitherT.rightT[Future, UpstreamErrorResponse](
      years.toList.map(PayeAtsMiddleTier(_, nino, None, None, None, None, None, includeBRDMessage = false))
    )

  private val taxPayer = Json.obj("name" -> Json.obj("forename" -> "Tom", "surname" -> "Miller"))

  private def call(
    ninoOpt: Option[String] = Some(nino),
    utrOpt: Option[String] = Some(utr),
    payeEnabled: Boolean = true,
    saEnabled: Boolean = true
  ) =
    service
      .getAtsYears(ninoOpt, utrOpt, payeEnabled, saEnabled, endYear, endYear, numberOfYears)
      .value
      .futureValue

  override def beforeEach(): Unit = {
    super.beforeEach()
    reset(npsService, saService)
  }

  "AtsYearsService for getAtsYears" must {

    "not call SA when PAYE returns every year" in {
      when(npsService.getAtsPayeDataMultipleYears(eqTo(nino), eqTo(allYears))(any())).thenReturn(paye(allYears*))

      call() mustBe Right(AtsYears(utr, "", "", Nil, allYears))
      verifyNoInteractions(saService)
    }

    "only ask SA for the years missing from PAYE" in {
      when(npsService.getAtsPayeDataMultipleYears(eqTo(nino), eqTo(allYears))(any())).thenReturn(paye(2022, 2023, 2024))
      when(saService.getATSListForYears(eqTo(utr), eqTo(Seq(2021)))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](Seq(2021)))
      when(saService.connectToSATaxpayerDetails(eqTo(utr))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](taxPayer))

      call() mustBe Right(AtsYears(utr, "Tom", "Miller", List(2021), List(2022, 2023, 2024)))
    }

    "ask SA for all years when PAYE is disabled" in {
      when(saService.getATSListForYears(eqTo(utr), eqTo(allYears))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](allYears))
      when(saService.connectToSATaxpayerDetails(eqTo(utr))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](taxPayer))

      call(payeEnabled = false) mustBe Right(AtsYears(utr, "Tom", "Miller", allYears, Nil))
      verifyNoInteractions(npsService)
    }

    "not call SA when it is disabled" in {
      when(npsService.getAtsPayeDataMultipleYears(eqTo(nino), eqTo(allYears))(any())).thenReturn(paye(2023, 2024))

      call(saEnabled = false) mustBe Right(AtsYears(utr, "", "", Nil, List(2023, 2024)))
      verifyNoInteractions(saService)
    }

    "not call PAYE when there is no nino(agent)" in {
      when(saService.getATSListForYears(eqTo(utr), eqTo(allYears))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](allYears))
      when(saService.connectToSATaxpayerDetails(eqTo(utr))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](taxPayer))

      call(ninoOpt = None).map(_.payeYears) mustBe Right(Nil)
      verifyNoInteractions(npsService)
    }

    "treat a NOT_FOUND from SA as no SA data" in {
      when(npsService.getAtsPayeDataMultipleYears(eqTo(nino), eqTo(allYears))(any())).thenReturn(paye(2024))
      when(saService.getATSListForYears(eqTo(utr), any())(any(), any()))
        .thenReturn(EitherT.leftT[Future, Seq[Int]](UpstreamErrorResponse("Not_Found", NOT_FOUND)))
      when(saService.connectToSATaxpayerDetails(eqTo(utr))(any(), any()))
        .thenReturn(EitherT.rightT[Future, UpstreamErrorResponse](taxPayer))

      call() mustBe Right(AtsYears(utr, "", "", Nil, List(2024)))
    }

    "return the error when PAYE fails" in {
      when(npsService.getAtsPayeDataMultipleYears(any(), any())(any()))
        .thenReturn(
          EitherT.leftT[Future, List[PayeAtsMiddleTier]](UpstreamErrorResponse("Paye fails", INTERNAL_SERVER_ERROR))
        )

      call().left.map(_.statusCode) mustBe Left(INTERNAL_SERVER_ERROR)
    }

    "return the error when SA fails with server error" in {
      when(npsService.getAtsPayeDataMultipleYears(any(), any())(any())).thenReturn(paye(2024))
      when(saService.getATSListForYears(eqTo(utr), any())(any(), any()))
        .thenReturn(EitherT.leftT[Future, Seq[Int]](UpstreamErrorResponse("SA fails", INTERNAL_SERVER_ERROR)))

      call().left.map(_.statusCode) mustBe Left(INTERNAL_SERVER_ERROR)
    }
  }
}
