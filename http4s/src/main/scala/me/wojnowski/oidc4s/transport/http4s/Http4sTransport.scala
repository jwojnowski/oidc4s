package me.wojnowski.oidc4s.transport.http4s

import me.wojnowski.oidc4s.transport.Transport
import me.wojnowski.oidc4s.transport.Transport.Error

import cats.effect.Concurrent
import cats.syntax.all._

import org.http4s.CacheDirective
import org.http4s.Headers
import org.http4s.Method
import org.http4s.Request
import org.http4s.Uri
import org.http4s.client.Client
import org.http4s.headers.Age
import org.http4s.headers.`Cache-Control`

import scala.concurrent.duration.Duration
import scala.concurrent.duration.FiniteDuration
import scala.util.control.NonFatal

import java.util.concurrent.TimeUnit

object Http4sTransport {

  def instance[F[_]: Concurrent](client: Client[F]): Transport[F] = new Transport[F] {

    override def get(url: String): F[Either[Transport.Error, Transport.Response]] =
      Uri.fromString(url) match {
        case Right(uri) =>
          client
            .run(Request[F](Method.GET, uri))
            .use { response =>
              response.as[String].map { data =>
                if (response.status.isSuccess)
                  Transport.Response(data, expiresIn = expiresIn(response.headers)).asRight[Error]
                else
                  Error.UnexpectedResponse(response.status.code, data.some).asLeft[Transport.Response].leftWiden[Error]
              }
            }
            .recover { case NonFatal(throwable) =>
              Error.UnexpectedError(throwable).asLeft[Transport.Response].leftWiden[Error]
            }

        case Left(_) =>
          Error.InvalidUrl(url).asLeft[Transport.Response].leftWiden[Error].pure[F]
      }

  }

  private def expiresIn(headers: Headers): Option[FiniteDuration] = {
    val maybeMaxAge =
      headers
        .get[`Cache-Control`]
        .flatMap(_.values.collectFirst { case CacheDirective.`max-age`(maxAge: FiniteDuration) => maxAge })

    val maybeAge =
      headers
        .get[Age]
        .map(age => FiniteDuration(age.age, TimeUnit.SECONDS))

    maybeMaxAge.map { maxAge =>
      maxAge - maybeAge.getOrElse(Duration.Zero)
    }
  }

}
