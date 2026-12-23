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
import com.google.inject.Inject
import common.models.AtsYears
import paye.services.NpsService
import play.api.http.Status.NOT_FOUND
import play.api.mvc.Request
import sa.services.SAService
import sa.transformers.ATSTaxpayerDataTransformer
import uk.gov.hmrc.http.{HeaderCarrier, UpstreamErrorResponse}

import scala.concurrent.{ExecutionContext, Future}

class AtsYearsService @Inject()(npsService: NpsService, saService: SAService)(implicit ec: ExecutionContext) {

  private type Result[A] = EitherT[Future, UpstreamErrorResponse, A]

  def getAtsYears(
    nino: Option[String],
    utr: Option[String],
    payeEnabled: Boolean,
    saEnabled: Boolean,
    payeEndYear: Int,
    saEndYear: Int,
    numberOfYears: Int
  )(implicit hc: HeaderCarrier, request: Request[_]): Result[AtsYears] = {

    val payeRange = (payeEndYear - numberOfYears + 1 to payeEndYear).toList

    val saRange   = (saEndYear - numberOfYears + 1 to saEndYear).toList

    for {
      payeYears <- getPayeYears(nino, payeEnabled, payeRange)
      saYears   <- getSaYears(utr, saEnabled, saRange.filterNot(payeYears.contains))
    } yield AtsYears(utr.getOrElse(""), saYears.forename, saYears.surname, saYears.years, payeYears.sorted)
  }

  private case class SaResult(forename: String, surname: String, years: List[Int])

  private def getPayeYears(nino: Option[String], payeEnabled: Boolean, years: List[Int])(implicit
    hc: HeaderCarrier
  ): Result[List[Int]] =
    nino match {
      case Some(n) if payeEnabled => npsService.getAtsPayeDataMultipleYears(n, years).map(_.map(_.taxYear))
      case _                      => EitherT.rightT(List.empty[Int])
    }

  private def getSaYears(utr: Option[String], saEnabled: Boolean, missingYears: List[Int])(implicit
    hc: HeaderCarrier,
    request: Request[_]
  ): Result[SaResult] =
    utr match {
      case Some(u) if saEnabled && missingYears.nonEmpty =>
        val result = for {
          years    <- saService.getATSListForYears(u, missingYears)
          taxPayer <- saService.connectToSATaxpayerDetails(u)
          details   = ATSTaxpayerDataTransformer(taxPayer).atsTaxpayerDataDTO.getOrElse(Map.empty)
        } yield SaResult(details.getOrElse("forename", ""), details.getOrElse("surname", ""), years.toList)

        result.recover { case e if e.statusCode == NOT_FOUND => SaResult("", "", Nil) }
      case _                                             => EitherT.rightT(SaResult("", "", Nil))
    }
}
